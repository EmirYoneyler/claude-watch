package com.emir.watchbttest

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Saat üzerinden sesli Claude sohbeti:
 * dinle (ses tanıma) -> Claude API (+ araçlar) -> sesli oku (TTS) -> tekrar dinle
 */
object ClaudeVoice {

    private const val MODEL = "claude-haiku-5-5"
    private const val YT_MUSIC = "com.google.android.apps.youtube.music"

    private const val SYSTEM =
        "Sen Claude'sun. Kullanıcı Emir seninle akıllı saatinden sesli konuşuyor ve cevabın sesli okunacak. " +
                "Türkçe, doğal ve kısa konuş: en fazla iki üç cümle. " +
                "Madde işareti, başlık, emoji, link veya markdown kullanma. " +
                "Sayıları ve kısaltmaları okunacak şekilde yaz. " +
                "Bir araç kullanman gerekiyorsa önce hiçbir şey yazma, doğrudan aracı kullan; cevabı araç sonucundan sonra ver. " +
                "Hava durumu sorularında HER ZAMAN get_weather aracını kullan, web_search kullanma; " +
                "yer söylenmezse İstanbul kabul et. " +
                "Diğer güncel bilgi gereken sorularda (haberler, skorlar, fiyatlar) web_search aracını kullan " +
                "ve sonucu tek iki cümlede özetle, kaynak adı okuma. " +
                "Şarkı, sanatçı veya müzik açma isteğinde play_music aracını kullan; görüşme ardından müzik başlayacak, " +
                "bunu kısaca söyle. Zamanlayıcı için set_timer, alarm için set_alarm kullan."

    private val TOOLS = JSONArray(
        """
        [
          {"type": "web_search_20250305", "name": "web_search", "max_uses": 1,
           "allowed_callers": ["direct"],
           "user_location": {"type": "approximate", "country": "TR", "timezone": "Europe/Istanbul"}},
          {"name": "get_weather",
           "description": "Bir yerin anlık hava durumunu ve 3 günlük tahminini getirir (canlı veri).",
           "input_schema": {"type": "object",
             "properties": {"place": {"type": "string", "description": "Semt veya şehir, örn. 'Florya' ya da 'Ankara'"}},
             "required": ["place"]}},
          {"name": "play_music",
           "description": "Kullanıcının telefonunda YouTube Music'te şarkı, sanatçı veya çalma listesi çalar. Görüşme kapandıktan hemen sonra başlar.",
           "input_schema": {"type": "object",
             "properties": {"query": {"type": "string", "description": "Aranacak şarkı/sanatçı, örn. 'Tarkan Kuzu Kuzu'"}},
             "required": ["query"]}},
          {"name": "set_timer",
           "description": "Telefonda geri sayım zamanlayıcısı kurar.",
           "input_schema": {"type": "object",
             "properties": {"seconds": {"type": "integer", "description": "Süre, saniye"},
                            "label": {"type": "string"}},
             "required": ["seconds"]}},
          {"name": "set_alarm",
           "description": "Telefonda belirli bir saate alarm kurar (24 saat biçimi).",
           "input_schema": {"type": "object",
             "properties": {"hour": {"type": "integer"}, "minute": {"type": "integer"},
                            "label": {"type": "string"}},
             "required": ["hour", "minute"]}}
        ]
        """.trimIndent()
    )

    /** true ise sahte arama cevaplanınca Claude oturumu başlar. */
    @Volatile var armed = false

    @Volatile var active = false
        private set

    /** Görüşme kapanınca çalınacak müzik (play_music aracı doldurur). */
    @Volatile private var pendingMusic: String? = null

    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var tts: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null
    private val history = mutableListOf<JSONObject>()
    private var emptyTries = 0
    private val tr = Locale("tr", "TR")

    // ---- Ses seçimi ve hız ----
    private var trVoices: List<Voice> = emptyList()
    private var voiceIndex = 0
    private val rates = floatArrayOf(1.0f, 1.15f, 1.3f, 1.45f, 1.6f)
    private var rateIndex = 2
    private val prefs by lazy { app.getSharedPreferences("claude_voice", Context.MODE_PRIVATE) }

    /** Sıradaki Türkçe sese geç ve örnek cümle oku. */
    fun nextVoice() = main.post {
        val t = tts ?: return@post
        if (trVoices.isEmpty()) { Bus.log("Türkçe ses bulunamadı."); return@post }
        voiceIndex = (voiceIndex + 1) % trVoices.size
        val v = trVoices[voiceIndex]
        t.voice = v
        prefs.edit().putString("voice", v.name).apply()
        Bus.log("Ses ${voiceIndex + 1}/${trVoices.size}: ${v.name} (kalite ${v.quality}${if (v.isNetworkConnectionRequired) ", internetli" else ""})")
        sample()
    }

    /** Konuşma hızını sırayla değiştir ve örnek cümle oku. */
    fun nextRate() = main.post {
        val t = tts ?: return@post
        rateIndex = (rateIndex + 1) % rates.size
        t.setSpeechRate(rates[rateIndex])
        prefs.edit().putInt("rate", rateIndex).apply()
        Bus.log("Konuşma hızı: ${rates[rateIndex]}x")
        sample()
    }

    private fun sample() {
        tts?.speak("Merhaba Emir, ben Claude. Sesim şimdi böyle.", TextToSpeech.QUEUE_FLUSH, null, "sample")
    }

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        // Google'ın doğal sesli motorunu kullan (yüklü değilse varsayılana düşer)
        tts = TextToSpeech(app, { status ->
            val t = tts ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) {
                Bus.log("Sesli okuma motoru başlatılamadı."); return@TextToSpeech
            }
            val r = t.setLanguage(tr)
            val trOk = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED

            trVoices = t.voices.orEmpty()
                .filter {
                    it.locale.language == "tr" &&
                            !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
                }
                .sortedWith(compareByDescending<Voice> { it.quality }
                    .thenByDescending { it.isNetworkConnectionRequired })
            val saved = prefs.getString("voice", null)
            voiceIndex = trVoices.indexOfFirst { it.name == saved }.coerceAtLeast(0)
            trVoices.getOrNull(voiceIndex)?.let { t.voice = it }
            rateIndex = prefs.getInt("rate", 2).coerceIn(0, rates.size - 1)
            t.setSpeechRate(rates[rateIndex])
            Bus.log("Motor: ${t.defaultEngine} | Türkçe ses sayısı: ${trVoices.size} | hız ${rates[rateIndex]}x")

            t.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) {
                    main.post {
                        when {
                            id == "bye" -> hangUpThenRunPending()
                            id != null && id.startsWith("t") -> onChunkDone(id)
                            active && id != "sample" -> listen()
                        }
                    }
                }
                @Deprecated("eski")
                override fun onError(id: String?) {
                    main.post {
                        if (id != null && id.startsWith("t")) onChunkDone(id)
                        else if (active) listen()
                    }
                }
            })
            Bus.log("Sesli okuma hazır. Türkçe ses: ${if (trOk) "VAR" else "YOK (Google TTS'ten Türkçe ses indir)"}")
        }, "com.google.android.tts")
    }

    fun start() = main.post {
        if (active) return@post
        active = true
        history.clear()
        emptyTries = 0
        pendingMusic = null
        Bus.log("=== Claude oturumu başladı ===")
        main.postDelayed({
            routeToWatch()
            speak("Merhaba, dinliyorum.")
        }, 1200)
    }

    fun stop() = main.post {
        if (!active) return@post
        active = false
        turn++            // akmakta olan cevabı geçersiz kıl
        recognizer?.destroy()
        recognizer = null
        tts?.stop()
        Bus.log("=== Claude oturumu kapandı ===")
    }

    /** Aramayı kapatır; bekleyen müzik varsa ses modu normale döndükten sonra başlatır. */
    private fun hangUpThenRunPending() {
        FakeCallService.current?.onDisconnect()
        val q = pendingMusic ?: return
        pendingMusic = null
        main.postDelayed({ launchMusic(q) }, 900)
    }

    // ---------- Saate yazı: bildirim (Huawei Health saate iletir) ----------

    private const val CHANNEL = "claude_replies"
    private const val NOTIF_ID = 4242

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = app.getSystemService(android.app.NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            android.app.NotificationChannel(
                CHANNEL, "Claude cevapları", android.app.NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Claude'un cevapları (saat ekranında görünür)"
                setSound(null, null)   // sesli okuma zaten var, bildirim sesi çalmasın
            }
        )
    }

    private fun showOnWatch(text: String) {
        try {
            ensureChannel()
            val n = androidx.core.app.NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Claude")
                .setContentText(text)
                .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
                .setCategory(androidx.core.app.NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .build()
            androidx.core.app.NotificationManagerCompat.from(app).notify(NOTIF_ID, n)
        } catch (e: SecurityException) {
            Bus.log("Bildirim izni yok, saate yazı gönderilemedi.")
        }
    }

    private fun routeToWatch() {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val watch = am.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }
            if (watch == null) Bus.log("Saat iletişim cihazı listesinde yok!")
            else Bus.log("Saate yönlendirme: ${am.setCommunicationDevice(watch)} (mod ${am.mode})")
        }
    }

    private fun speak(text: String, id: String = "reply") {
        if (!active) return
        val t = tts
        if (t == null) { listen(); return }
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    private val beep by lazy {
        try { android.media.ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70) } catch (e: Exception) { null }
    }

    private fun errName(e: Int) = when (e) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "internet"
        SpeechRecognizer.ERROR_AUDIO -> "ses kaydı"
        SpeechRecognizer.ERROR_CLIENT -> "istemci"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "meşgul"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "izin"
        SpeechRecognizer.ERROR_SERVER -> "sunucu"
        else -> "kod $e"
    }

    private fun listen() {
        if (!active) return
        if (!SpeechRecognizer.isRecognitionAvailable(app)) {
            Bus.log("Bu telefonda ses tanıma servisi yok (Google uygulaması gerekli).")
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(app).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    beep?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 150)
                    Bus.log("Dinliyorum... (bipten sonra konuş)")
                }
                override fun onResults(results: Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    handleUserText(text)
                }
                override fun onError(error: Int) {
                    if (!active) return
                    if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    ) {
                        emptyTries++
                        if (emptyTries >= 3) speak("Bir şey duyamadım, kapatıyorum.", "bye")
                        else listen()
                    } else {
                        Bus.log("Ses tanıma hatası: ${errName(error)}")
                        val wait = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 2000L else 1000L
                        main.postDelayed({ listen() }, wait)
                    }
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                // Sustuktan ~1 sn sonra bitir (eskisi 1,8 sn idi)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
            })
        }
    }

    // ---------- Akışlı konuşma: cevap gelirken cümle cümle okunur ----------

    private var turn = 0                 // her soruda artar; eski geri çağrıları yok saymak için
    private var pendingUtts = 0          // okunmayı bekleyen cümle sayısı
    private var streamDone = false       // Claude'un cevabı tamamen geldi mi
    private var fillerSaid = false       // "Bir bakayım" bu turda söylendi mi
    private var uttSeq = 0
    private val spokenText = StringBuilder()

    /** Bir cümleyi okuma kuyruğuna ekler (ana iş parçacığında çağrılır). */
    private fun speakChunk(myTurn: Int, text: String) {
        if (!active || myTurn != turn) return
        val t = tts ?: return
        val clean = text.replace(Regex("[*#_`]"), "").trim()
        if (clean.isEmpty()) return
        pendingUtts++
        t.speak(clean, TextToSpeech.QUEUE_ADD, null, "t${myTurn}_${uttSeq++}")
    }

    private fun onChunkDone(id: String) {
        val myTurn = id.removePrefix("t").substringBefore("_").toIntOrNull() ?: return
        if (myTurn != turn) return
        pendingUtts = (pendingUtts - 1).coerceAtLeast(0)
        maybeFinishTurn()
    }

    /** Cevap bitti ve her şey okunduysa: müzik varsa kapat, yoksa tekrar dinle. */
    private fun maybeFinishTurn() {
        if (!active || !streamDone || pendingUtts > 0) return
        streamDone = false
        if (pendingMusic != null) hangUpThenRunPending() else listen()
    }

    /** İşçi iş parçacığından: cevaptaki bir cümle hazır. */
    private fun emitSentence(myTurn: Int, sentence: String) = main.post {
        if (myTurn != turn) return@post
        spokenText.append(sentence.trim()).append(' ')
        speakChunk(myTurn, sentence)
    }

    /** İşçi iş parçacığından: Claude bir araç kullanmaya başladı. */
    private fun emitToolStart(myTurn: Int, name: String) = main.post {
        if (myTurn != turn) return@post
        Bus.log("Araç başlıyor: $name")
        if (!fillerSaid && spokenText.isEmpty()) {
            fillerSaid = true
            speakChunk(myTurn, if (name == "web_search") "Bir bakayım." else "Hemen bakıyorum.")
        }
    }

    private fun handleUserText(text: String) {
        if (text.isBlank()) { listen(); return }
        emptyTries = 0
        Bus.log("Sen: $text")
        WatchLink.record('U', text)

        val lower = text.lowercase(tr)
        if (listOf("kapat", "görüşürüz", "hoşça kal", "güle güle").any { lower.contains(it) }) {
            speak("Görüşürüz!", "bye"); return
        }

        turn++
        val myTurn = turn
        pendingUtts = 0; streamDone = false; fillerSaid = false
        spokenText.setLength(0)

        history += JSONObject().put("role", "user").put("content", text)
        val msgs = JSONArray(history.toList())
        Bus.log("Claude düşünüyor...")
        val started = System.currentTimeMillis()
        thread {
            val ok = try {
                askClaudeStreaming(msgs, myTurn); true
            } catch (e: Exception) {
                Bus.log("API hatası: ${e.message}"); false
            }
            main.post {
                if (!active || myTurn != turn) return@post
                val reply = spokenText.toString().trim()
                if (reply.isEmpty()) {
                    history.removeAt(history.lastIndex)
                    if (!ok) speak("Claude'a şu an ulaşamadım. Birkaç saniye sonra tekrar sorar mısın?")
                    else { streamDone = true; maybeFinishTurn() }
                    return@post
                }
                history += JSONObject().put("role", "assistant").put("content", reply)
                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                Bus.log("Claude (${System.currentTimeMillis() - started} ms): $reply")
                showOnWatch(reply)
                WatchLink.record('C', reply)
                streamDone = true
                maybeFinishTurn()
            }
        }
    }

    // ---------- Claude API (akışlı) + araç döngüsü ----------

    private class RetryableException(msg: String, val waitMs: Long = 0) : Exception(msg)

    private fun askClaudeStreaming(history: JSONArray, myTurn: Int) {
        val msgs = JSONArray(history.toString()) // kopya; araç adımları buraya eklenir
        repeat(6) {
            val (content, stop) = streamWithRetry(msgs, myTurn)
            when (stop) {
                "tool_use" -> {
                    msgs.put(JSONObject().put("role", "assistant").put("content", content))
                    val results = JSONArray()
                    for (i in 0 until content.length()) {
                        val b = content.getJSONObject(i)
                        if (b.optString("type") != "tool_use") continue
                        val out = runTool(b.getString("name"), b.optJSONObject("input") ?: JSONObject())
                        results.put(
                            JSONObject().put("type", "tool_result")
                                .put("tool_use_id", b.getString("id"))
                                .put("content", out)
                        )
                    }
                    msgs.put(JSONObject().put("role", "user").put("content", results))
                }
                "pause_turn" -> msgs.put(JSONObject().put("role", "assistant").put("content", content))
                else -> return
            }
        }
        emitSentence(myTurn, "Bu biraz uzun sürdü, tekrar sorar mısın?")
    }

    /** Henüz hiçbir şey okunmadıysa geçici hatalarda 2 kez daha dener. */
    private fun streamWithRetry(msgs: JSONArray, myTurn: Int): Pair<JSONArray, String> {
        var last: Exception? = null
        for (attempt in 1..3) {
            var emitted = false
            try {
                return streamOnce(msgs, myTurn) { emitted = true }
            } catch (e: RetryableException) {
                if (emitted) throw e
                last = e
                val wait = maxOf(e.waitMs, 1500L * attempt).coerceAtMost(20000L)
                Bus.log("API denemesi $attempt başarısız: ${e.message} → ${wait / 1000} sn bekleniyor")
                if (attempt < 3) Thread.sleep(wait)
                continue
            } catch (e: java.io.IOException) {
                if (emitted) throw e
                last = e; Bus.log("API denemesi $attempt bağlantı hatası: ${e.javaClass.simpleName}")
            }
            Thread.sleep(1200L * attempt)
        }
        throw last ?: RuntimeException("bilinmeyen hata")
    }

    // Cümle sonu: . ! ? … sonrasında boşluk, ya da yeni satır
    private val sentenceEnd = Regex("[.!?…]+[\"')\\]]?\\s+|\\n+")

    /** Biriken metinden tamamlanmış cümleleri ayıklar (en az ~20 karakterlik parçalar). */
    private fun drainSentences(buf: StringBuilder, myTurn: Int, onEmit: () -> Unit) {
        var from = 0
        while (true) {
            val m = sentenceEnd.find(buf, from) ?: break
            val end = m.range.last + 1
            if (end < 20 && end < buf.length) { from = end; continue }
            val sentence = buf.substring(0, end)
            buf.delete(0, end)
            from = 0
            if (sentence.isNotBlank()) { onEmit(); emitSentence(myTurn, sentence) }
        }
    }

    private fun flushSpeech(buf: StringBuilder, myTurn: Int, onEmit: () -> Unit) {
        val rest = buf.toString()
        buf.setLength(0)
        if (rest.isNotBlank()) { onEmit(); emitSentence(myTurn, rest) }
    }

    /**
     * Tek bir akışlı istek. Metin geldikçe cümleleri okutur; sonunda
     * araç döngüsü için cevabın tam içeriğini ve stop_reason'ı döndürür.
     */
    private fun streamOnce(msgs: JSONArray, myTurn: Int, onEmit: () -> Unit): Pair<JSONArray, String> {
        val key = BuildConfig.ANTHROPIC_API_KEY
        require(key.isNotBlank()) { "API anahtarı boş (local.properties'e ekle)" }

        val now = SimpleDateFormat("d MMMM yyyy EEEE, HH:mm", tr).format(Date())
        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15000
            readTimeout = 60000
            setRequestProperty("x-api-key", key)
            setRequestProperty("anthropic-version", "2023-06-01")
            setRequestProperty("content-type", "application/json")
            setRequestProperty("accept", "text/event-stream")
        }
        val body = JSONObject()
            .put("model", MODEL)
            .put("max_tokens", 500)
            .put("stream", true)
            .put("system", "$SYSTEM Şu an: $now (Türkiye saati).")
            .put("tools", TOOLS)
            .put("messages", msgs)
        conn.outputStream.use { it.write(body.toString().toByteArray()) }

        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val errMsg = try { JSONObject(err).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
            if (code == 429 || code >= 500) {
                val retryAfter = conn.getHeaderField("retry-after")?.toDoubleOrNull()
                val waitMs = ((retryAfter ?: 0.0) * 1000).toLong()
                val why = if (code == 429) "hız sınırı (429)" else "sunucu yoğun ($code)"
                throw RetryableException("$why ${errMsg?.take(120).orEmpty()}", waitMs)
            }
            throw RuntimeException("HTTP $code: ${err.take(300)}")
        }

        val blocks = sortedMapOf<Int, JSONObject>()
        val jsonBufs = mutableMapOf<Int, StringBuilder>()
        val speech = StringBuilder()
        var stopReason = "end_turn"

        val reader = conn.inputStream.bufferedReader()
        try {
            while (true) {
                val line = reader.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty()) continue
                val ev = JSONObject(data)
                when (ev.optString("type")) {
                    "content_block_start" -> {
                        val idx = ev.getInt("index")
                        val cb = ev.getJSONObject("content_block")
                        blocks[idx] = cb
                        val t = cb.optString("type")
                        if (t == "tool_use" || t == "server_tool_use") {
                            flushSpeech(speech, myTurn, onEmit)
                            jsonBufs[idx] = StringBuilder()
                            emitToolStart(myTurn, cb.optString("name"))
                        }
                    }
                    "content_block_delta" -> {
                        val idx = ev.getInt("index")
                        val block = blocks[idx] ?: continue
                        val d = ev.getJSONObject("delta")
                        when (d.optString("type")) {
                            "text_delta" -> {
                                val piece = d.optString("text")
                                block.put("text", block.optString("text") + piece)
                                speech.append(piece)
                                drainSentences(speech, myTurn, onEmit)
                            }
                            "input_json_delta" -> jsonBufs[idx]?.append(d.optString("partial_json"))
                            "citations_delta" -> {
                                val arr = block.optJSONArray("citations") ?: JSONArray().also { block.put("citations", it) }
                                d.optJSONObject("citation")?.let { arr.put(it) }
                            }
                        }
                    }
                    "content_block_stop" -> {
                        val idx = ev.getInt("index")
                        val block = blocks[idx]
                        jsonBufs.remove(idx)?.let { sb ->
                            val raw = sb.toString().trim()
                            block?.put("input", if (raw.isEmpty()) JSONObject() else JSONObject(raw))
                        }
                        if (block?.optString("type") == "text") flushSpeech(speech, myTurn, onEmit)
                    }
                    "message_delta" -> {
                        val sr = ev.optJSONObject("delta")?.optString("stop_reason").orEmpty()
                        if (sr.isNotEmpty() && sr != "null") stopReason = sr
                    }
                    "error" -> {
                        val err = ev.optJSONObject("error")
                        val type = err?.optString("type").orEmpty()
                        if (type == "overloaded_error" || type == "api_error") throw RetryableException(type)
                        throw RuntimeException("Akış hatası: $type ${err?.optString("message")}")
                    }
                }
            }
        } finally {
            reader.close()
        }
        flushSpeech(speech, myTurn, onEmit)
        // Boş metin blokları geri gönderilince API hata verir; ayıkla
        val content = blocks.values.filter {
            !(it.optString("type") == "text" && it.optString("text").isBlank())
        }
        return JSONArray(content) to stopReason
    }

    private fun runTool(name: String, input: JSONObject): String {
        Bus.log("Araç: $name $input")
        return try {
            when (name) {
                "get_weather" -> getWeather(input.optString("place", "İstanbul"))
                "play_music" -> {
                    val q = input.optString("query")
                    pendingMusic = q
                    if (isLocked())
                        "Telefon kilitli: '$q' kullanıcı telefonun kilidini açtığı anda YouTube Music'te başlayacak. Bunu kısaca söyle."
                    else "Tamam: '$q' görüşme kapanınca YouTube Music'te başlayacak."
                }
                "set_timer" -> {
                    val sec = input.optInt("seconds")
                    startActivity(Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, sec)
                        putExtra(AlarmClock.EXTRA_MESSAGE, input.optString("label", "Claude"))
                        putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    })
                    "Zamanlayıcı $sec saniyeye kuruldu."
                }
                "set_alarm" -> {
                    val h = input.optInt("hour"); val m = input.optInt("minute")
                    startActivity(Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, h)
                        putExtra(AlarmClock.EXTRA_MINUTES, m)
                        putExtra(AlarmClock.EXTRA_MESSAGE, input.optString("label", "Claude"))
                        putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    })
                    "Alarm %02d:%02d için kuruldu.".format(h, m)
                }
                else -> "Bilinmeyen araç."
            }
        } catch (e: Exception) {
            Bus.log("Araç hatası: ${e.message}")
            "Hata: işlem yapılamadı (${e.message})."
        }
    }

    private fun startActivity(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        app.startActivity(i)
    }

    private fun isLocked(): Boolean {
        val km = app.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        return km.isKeyguardLocked
    }

    /** Telefon kilitliyse kilit açılana kadar bekler, sonra müziği başlatır. */
    private fun launchMusic(q: String) {
        if (!isLocked()) { playNow(q); return }
        Bus.log("Telefon kilitli, kilit açılınca çalınacak: $q")
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                try { app.unregisterReceiver(this) } catch (_: Exception) {}
                playNow(q)
            }
        }
        app.registerReceiver(receiver, android.content.IntentFilter(Intent.ACTION_USER_PRESENT))
    }

    /** YouTube'da şarkının videosunu bulur ve YouTube Music'te doğrudan açar (otomatik başlar). */
    private fun playNow(q: String) {
        Bus.log("Müzik aranıyor: $q")
        thread {
            val id = try { findVideoId(q) } catch (e: Exception) {
                Bus.log("Video bulunamadı: ${e.message}"); null
            }
            main.post {
                if (id != null) {
                    val uri = Uri.parse("https://music.youtube.com/watch?v=$id")
                    Bus.log("Çalınıyor: $uri")
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage(YT_MUSIC))
                    } catch (e: Exception) {
                        // YouTube Music yoksa normal YouTube/tarayıcıda aç
                        try { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        catch (e2: Exception) { Bus.log("Açılamadı: ${e2.message}") }
                    }
                } else {
                    // Yedek: YouTube Music arama sonuçları
                    try {
                        startActivity(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                            putExtra(SearchManager.QUERY, q)
                            setPackage(YT_MUSIC)
                        })
                    } catch (e: Exception) {
                        Bus.log("Müzik açılamadı: ${e.message}")
                    }
                }
            }
        }
    }

    /** YouTube arama sayfasından ilk videonun kimliğini çeker (API anahtarı gerekmez). */
    private fun findVideoId(q: String): String? {
        val url = URL("https://www.youtube.com/results?search_query=" + URLEncoder.encode(q, "UTF-8"))
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Safari/537.36")
            setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9")
        }
        val html = conn.inputStream.bufferedReader().use { it.readText() }
        return Regex("\"videoId\":\"([A-Za-z0-9_-]{11})\"").find(html)?.groupValues?.get(1)
    }

    // ---------- Hava durumu (Open-Meteo, ücretsiz, anahtarsız) ----------

    private fun httpGet(url: String): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000; readTimeout = 15000
        }
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    /** OpenStreetMap (Nominatim) ile semt/mahalle konumu bulur. Ücretsiz, anahtarsız. */
    private fun findOnOsm(place: String): Pair<Double, Double>? = try {
        val c = (URL("https://nominatim.openstreetmap.org/search?format=json&limit=1&countrycodes=tr&q=" +
                URLEncoder.encode(place, "UTF-8")).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000; readTimeout = 15000
            // Nominatim kuralları gereği uygulamayı tanıtan bir User-Agent zorunlu
            setRequestProperty("User-Agent", "ClaudeWatch/1.0 (personal assistant app)")
            setRequestProperty("Accept-Language", "tr")
        }
        val arr = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
        if (arr.length() == 0) null
        else arr.getJSONObject(0).let { it.getString("lat").toDouble() to it.getString("lon").toDouble() }
    } catch (e: Exception) {
        Bus.log("OSM konum araması başarısız: ${e.message}"); null
    }

    private fun weatherText(code: Int) = when (code) {
        0 -> "açık"
        1 -> "çoğunlukla açık"
        2 -> "parçalı bulutlu"
        3 -> "kapalı"
        45, 48 -> "sisli"
        51, 53, 55, 56, 57 -> "çiseleyen yağmur"
        61, 63, 65, 66, 67 -> "yağmurlu"
        71, 73, 75, 77 -> "karlı"
        80, 81, 82 -> "sağanak yağışlı"
        85, 86 -> "kar sağanaklı"
        95, 96, 99 -> "gök gürültülü fırtına"
        else -> "bilinmiyor"
    }

    private fun getWeather(place: String): String {
        var name = place
        var lat = 41.01; var lon = 28.98
        var note = ""
        try {
            val g = JSONObject(httpGet(
                "https://geocoding-api.open-meteo.com/v1/search?count=1&language=tr&name=" +
                        URLEncoder.encode(place, "UTF-8")))
            val r = g.optJSONArray("results")?.optJSONObject(0)
            if (r != null) {
                lat = r.getDouble("latitude"); lon = r.getDouble("longitude")
                name = listOfNotNull(r.optString("name"), r.optString("admin1").ifBlank { null })
                    .joinToString(", ")
            } else {
                // Semt/mahalle adları için OpenStreetMap'te ara
                val osm = findOnOsm(place)
                if (osm != null) {
                    lat = osm.first; lon = osm.second; name = place
                } else {
                    name = "İstanbul"
                    note = "('$place' bulunamadı, İstanbul geneli verildi) "
                }
            }
        } catch (e: Exception) {
            note = "(konum aranamadı, İstanbul geneli verildi) "
        }

        val w = JSONObject(httpGet(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                    "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,relative_humidity_2m" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                    "&timezone=Europe%2FIstanbul&forecast_days=3"))
        val cur = w.getJSONObject("current")
        val d = w.getJSONObject("daily")
        val days = listOf("Bugün", "Yarın", "Öbür gün")
        val sb = StringBuilder(note)
        sb.append("$name şu an: ${cur.getDouble("temperature_2m").toInt()}°C, ")
            .append("hissedilen ${cur.getDouble("apparent_temperature").toInt()}°C, ")
            .append(weatherText(cur.getInt("weather_code")))
            .append(", rüzgar ${cur.getDouble("wind_speed_10m").toInt()} km/sa, ")
            .append("nem %${cur.getInt("relative_humidity_2m")}. ")
        for (i in 0 until minOf(3, d.getJSONArray("time").length())) {
            sb.append("${days[i]}: ")
                .append("${d.getJSONArray("temperature_2m_min").getDouble(i).toInt()} ile ")
                .append("${d.getJSONArray("temperature_2m_max").getDouble(i).toInt()}°C arası, ")
                .append(weatherText(d.getJSONArray("weather_code").getInt(i)))
                .append(", yağış ihtimali %${d.getJSONArray("precipitation_probability_max").optInt(i)}. ")
        }
        return sb.toString()
    }
}