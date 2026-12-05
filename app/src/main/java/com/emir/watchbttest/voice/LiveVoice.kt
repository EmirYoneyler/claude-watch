package com.emir.watchbttest.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.Config
import com.emir.watchbttest.usage.FeatureLog
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * DENEME: Jarvis'in "hızlı ağzı". Mikrofon sesini canlı ses API'sine WebSocket ile akıtır, gelen sesi çalar.
 * Canlı model yalnızca aktarıcıdır; işi [LiveBridge] üzerinden (jarvis_yap) mevcut Claude araç döngüsüne devreder.
 *
 * Emir araya girerse sunucu "interrupted" bildirir: çalan ses hemen kesilir ve [Listener.onInterrupted] çağrılır
 * (VoiceSession orada Speaker'ı da susturur). Uzun süren bir iş devredilince model "Başladım, bitince haber veririm"
 * der ve bağlantı kapanır; iş bitince telefon zaten Emir'i arar.
 *
 * Ölçüm: "sen sustun → ilk ses" süresi ve araya girme denemeleri [FeatureLog]'a yazılır (yalnızca süre/sayı).
 * Bütün metotlar herhangi bir iş parçacığından çağrılabilir; geri çağrılar arka plan iş parçacığında gelir.
 */
class LiveVoice(
    context: Context,
    private val bridge: LiveBridge,
    private val listener: Listener
) {

    interface Listener {
        fun onReady()
        /** Emir araya girdi: konuşan her şey hemen susmalı. */
        fun onInterrupted()
        fun onUserText(text: String) {}
        fun onModelText(text: String) {}
        /** Bağlantı bitti. [longJob]: uzun iş devredildi, görüşme bilerek kapanıyor. */
        fun onEnded(reason: String, longJob: Boolean)
    }

    private val app = context.applicationContext
    private val ended = AtomicBoolean(false)
    private val http = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private val workers = Executors.newCachedThreadPool()

    private var socket: WebSocket? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private val playQueue = LinkedBlockingQueue<ByteArray>()
    private val cancelled = HashSet<String>()

    @Volatile private var ready = false
    @Volatile private var lastVoiceAt = 0L
    @Volatile private var lastTryAt = 0L
    @Volatile private var playingUntil = 0L
    @Volatile private var lastActivityAt = System.currentTimeMillis()
    @Volatile private var closeAfterTurn = false
    @Volatile private var closeDeadline = 0L

    /** Bağlanır; hata olursa [Listener.onEnded] çağrılır. */
    fun start(apiKey: String) {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            finish("Mikrofon izni yok", false)
            return
        }
        // Anahtar adrese eklenir; adres ve anahtar günlüğe ASLA yazılmaz
        val req = Request.Builder().url("${Config.Live.ENDPOINT}?key=$apiKey").build()
        AppLog.log("Canlı ses: bağlanılıyor…")
        socket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(LiveProtocol.setup(Config.Live.MODEL, Config.Live.VOICE_NAME).toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) = handle(text)

            // Canlı API JSON'u ikili çerçevede de gönderebilir
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                finish("Bağlantı kapandı ($code)", false)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                // t.message adres içerebilir; yalnızca durum kodunu yaz
                finish("Bağlantı hatası" + (response?.code?.let { " (HTTP $it)" } ?: ""), false)
            }
        })
        thread(name = "live-idle", isDaemon = true) { watchdog() }
    }

    fun stop(reason: String = "Görüşme bitti") = finish(reason, false)

    /** Çalan sesi hemen keser (yerel kuyruk + AudioTrack tamponu). */
    fun flushPlayback() {
        playQueue.clear()
        playingUntil = 0
        try {
            track?.pause()
            track?.flush()
            track?.play()
        } catch (e: Exception) {
        }
    }

    // ---------- Sunucu mesajları ----------

    private fun handle(text: String) {
        for (e in LiveProtocol.parse(text)) {
            lastActivityAt = System.currentTimeMillis()
            when (e) {
                is LiveProtocol.Event.SetupComplete -> {
                    ready = true
                    AppLog.log("Canlı ses hazır.")
                    startAudio()
                    listener.onReady()
                }
                is LiveProtocol.Event.Audio -> onModelAudio(e.pcm)
                is LiveProtocol.Event.Interrupted -> {
                    FeatureLog.recordMetric(FeatureLog.M_BARGE_OK, 1, FeatureLog.ENGINE_LIVE)
                    flushPlayback()
                    listener.onInterrupted()
                }
                is LiveProtocol.Event.TurnComplete -> if (closeAfterTurn) closeWhenDrained()
                is LiveProtocol.Event.InputText -> listener.onUserText(e.text)
                is LiveProtocol.Event.OutputText -> listener.onModelText(e.text)
                is LiveProtocol.Event.ToolCall -> onToolCall(e)
                is LiveProtocol.Event.ToolCancel -> synchronized(cancelled) { cancelled.addAll(e.ids) }
                is LiveProtocol.Event.GoAway -> AppLog.log("Canlı ses: sunucu bağlantıyı kapatacak (${e.timeLeft}).")
            }
        }
    }

    private fun onModelAudio(pcm: ByteArray) {
        val now = System.currentTimeMillis()
        // "Sen sustun → ilk ses": son duyulan sesten bu turun ilk sesine kadar
        val v = lastVoiceAt
        if (v != 0L) {
            lastVoiceAt = 0
            FeatureLog.recordMetric(FeatureLog.M_FIRST_SOUND, (now - v).coerceAtLeast(0), FeatureLog.ENGINE_LIVE)
        }
        playingUntil = maxOf(playingUntil, now) + pcm.size * 1000L / (LiveProtocol.OUTPUT_RATE * 2)
        playQueue.offer(pcm)
    }

    private fun onToolCall(c: LiveProtocol.Event.ToolCall) {
        val socket = socket ?: return
        if (c.name != LiveProtocol.TOOL) {
            socket.send(LiveProtocol.toolResponse(c.id, c.name, "Bilinmeyen araç; yalnızca jarvis_yap var.").toString())
            return
        }
        workers.execute {
            val r = try {
                bridge.handle(c.args.optString("istek"))
            } catch (e: Exception) {
                LiveBridge.Result("Jarvis'in beyni cevap vermedi.", ok = false)
            }
            FeatureLog.record(LiveProtocol.TOOL, r.ok, FeatureLog.VOICE)
            val dropped = synchronized(cancelled) { cancelled.remove(c.id) }
            if (dropped || ended.get()) return@execute // Emir araya girdi: eski sonuç söylenmesin
            if (r.longJob) {
                closeAfterTurn = true
                closeDeadline = System.currentTimeMillis() + CLOSE_WAIT_MS
            }
            socket.send(LiveProtocol.toolResponse(c.id, c.name, r.text).toString())
        }
    }

    /** Model "başladım, bitince haber veririm" dedikten ve ses çalındıktan sonra bağlantıyı kapatır. */
    private fun closeWhenDrained() {
        workers.execute {
            while (playingUntil > System.currentTimeMillis() && System.currentTimeMillis() < closeDeadline) Thread.sleep(150)
            finish("Uzun iş başladı", true)
        }
    }

    // ---------- Ses ----------

    private fun startAudio() {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        try { am.mode = AudioManager.MODE_IN_COMMUNICATION } catch (e: Exception) {}

        val inMin = AudioRecord.getMinBufferSize(
            LiveProtocol.INPUT_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = try {
            @Suppress("MissingPermission")
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, LiveProtocol.INPUT_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(inMin, 6400)
            )
        } catch (e: Exception) {
            finish("Mikrofon açılamadı", false)
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            finish("Mikrofon açılamadı", false)
            return
        }
        // Yankı giderme: hoparlörden çıkan ses mikrofona girip kendini "araya girme" sanmasın
        try { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.enabled = true } catch (e: Exception) {}
        try { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.enabled = true } catch (e: Exception) {}
        record = rec

        val outMin = AudioTrack.getMinBufferSize(
            LiveProtocol.OUTPUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val tr = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(LiveProtocol.OUTPUT_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
            )
            .setBufferSizeInBytes(maxOf(outMin, 9600))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        tr.play()
        track = tr

        rec.startRecording()
        thread(name = "live-mic", isDaemon = true) { micLoop(rec) }
        thread(name = "live-play", isDaemon = true) { playLoop(tr) }
    }

    private fun micLoop(rec: AudioRecord) {
        val buf = ByteArray(LiveProtocol.INPUT_RATE / 10 * 2) // 100 ms
        while (!ended.get()) {
            val n = rec.read(buf, 0, buf.size)
            if (n <= 0) continue
            val now = System.currentTimeMillis()
            if (rms(buf, n) > VOICE_RMS) {
                lastVoiceAt = now
                lastActivityAt = now
                // Model konuşurken Emir'in sesi duyuldu: araya girme denemesi
                if (playingUntil > now && now - lastTryAt > TRY_GAP_MS) {
                    lastTryAt = now
                    FeatureLog.recordMetric(FeatureLog.M_BARGE_TRY, 1, FeatureLog.ENGINE_LIVE)
                }
            }
            if (ready) socket?.send(LiveProtocol.audioChunk(buf, n).toString())
        }
    }

    private fun playLoop(tr: AudioTrack) {
        while (!ended.get()) {
            val chunk = playQueue.poll(200, TimeUnit.MILLISECONDS) ?: continue
            try { tr.write(chunk, 0, chunk.size) } catch (e: Exception) { return }
        }
    }

    private fun watchdog() {
        while (!ended.get()) {
            Thread.sleep(2000)
            if (System.currentTimeMillis() - lastActivityAt > IDLE_MS) {
                finish("Uzun süre sessizlik", false)
                return
            }
        }
    }

    private fun finish(reason: String, longJob: Boolean) {
        if (!ended.compareAndSet(false, true)) return
        AppLog.log("Canlı ses bitti: $reason")
        try { socket?.close(1000, null) } catch (e: Exception) {}
        try { record?.stop() } catch (e: Exception) {}
        try { record?.release() } catch (e: Exception) {}
        try { track?.stop() } catch (e: Exception) {}
        try { track?.release() } catch (e: Exception) {}
        record = null
        track = null
        workers.shutdown()
        http.dispatcher.executorService.shutdown()
        listener.onEnded(reason, longJob)
    }

    private fun rms(b: ByteArray, n: Int): Int {
        var sum = 0L
        var i = 0
        var count = 0
        while (i + 1 < n) {
            val s = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xff)).toShort().toInt()
            sum += abs(s).toLong()
            count++
            i += 2
        }
        return if (count == 0) 0 else (sum / count).toInt()
    }

    private companion object {
        /** Ortalama genlik eşiği (0-32767): bunun üstü "konuşma var" sayılır. Telefonda denenip ayarlanmalı: KONTROL ET. */
        const val VOICE_RMS = 900
        const val TRY_GAP_MS = 1500L
        const val IDLE_MS = 120_000L
        const val CLOSE_WAIT_MS = 15_000L
    }
}
