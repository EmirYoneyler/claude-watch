package com.emir.watchbttest.events

import android.content.Context
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.Config
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Olay kapısı: ntfy tarzı bir konuya (Config.Events) sürekli açık abonelik. Servisler konuya imzalı kısa bir JSON POST eder;
 * burada akış satır satır okunur, HER olayın HMAC imzası doğrulanır ([EventAuth.parse]), doğrulananlar [EventTriage]'a gider.
 * İmzasız / eski / bozuk ileti işlenmez, yalnızca günlüğe kısa bir not düşer.
 *
 * Ayakta kalma: [AssistantService] açılışta [start] çağırır; [Watchdog] her 30 dakikada [start]'ı yeniden çağırır
 * (iş parçacığı ölmüşse yeniden kurar, akış sessizleşmişse bağlantıyı keser). Kopunca üstel bekleme (2 sn → 5 dk) ile yeniden bağlanır.
 * Kopukluk sırasında kaçanlar için bağlanırken `since=<son ntfy kimliği>` verilir; sunucu kaçırılanları yeniden yollar.
 * (Tekrar gelenleri [EventStore] kimlik/içerik kontrolü zaten eler.)
 */
object EventGate {

    private const val PREFS = "event_gate"
    private const val KEY_SINCE = "since"
    private const val FIRST_SINCE = "1h"
    private const val MIN_BACKOFF_MS = 2_000L
    private const val MAX_BACKOFF_MS = 5L * 60 * 1000
    /** ntfy 45 sn'de bir "keepalive" satırı yollar; bu kadar sessizlik ölü bağlantı demektir. */
    private const val STALE_MS = 150_000L

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(STALE_MS, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "olay-isleyici").apply { isDaemon = true } }

    @Volatile private var thread: Thread? = null
    @Volatile private var call: Call? = null
    @Volatile private var lastLineAt = 0L
    @Volatile var connected = false; private set
    @Volatile var lastEventAt = 0L; private set
    @Volatile var rejected = 0; private set
    @Volatile var lastError = ""; private set

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Kapı ayarlıysa abonelik iş parçacığını başlatır; zaten çalışıyorsa zararsız (ölü/sessiz bağlantıyı yeniler). */
    @Synchronized
    fun start(context: Context) {
        if (!Config.Events.configured()) return
        val app = context.applicationContext
        val t = thread
        if (t != null && t.isAlive) {
            if (connected && System.currentTimeMillis() - lastLineAt > STALE_MS) {
                AppLog.log("Olay kapısı: akış sessiz, bağlantı yenileniyor.")
                call?.cancel()
            }
            return
        }
        thread = Thread({ loop(app) }, "olay-kapisi").apply { isDaemon = true; start() }
    }

    fun stop() {
        thread?.interrupt()
        call?.cancel()
        thread = null
        connected = false
    }

    private fun loop(app: Context) {
        var backoff = MIN_BACKOFF_MS
        while (!Thread.currentThread().isInterrupted) {
            val started = System.currentTimeMillis()
            var gotAny = false
            try {
                gotAny = readStream(app)
                lastError = ""
            } catch (e: InterruptedException) {
                return
            } catch (e: Exception) {
                lastError = e.message?.take(80) ?: e.javaClass.simpleName
                if (!(e is java.io.IOException && call?.isCanceled() == true)) AppLog.log("Olay kapısı koptu: $lastError")
            }
            connected = false
            // Bağlantı bir süre sağlıksız yaşadıysa ya da veri aldıysa beklemeyi başa al
            if (gotAny || System.currentTimeMillis() - started > 60_000) backoff = MIN_BACKOFF_MS
            try { Thread.sleep(backoff) } catch (e: InterruptedException) { return }
            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    /** Bir bağlantı boyunca akışı okur; akış bitince/koparsa döner. true: en az bir ileti alındı. */
    private fun readStream(app: Context): Boolean {
        val since = prefs(app).getString(KEY_SINCE, null) ?: FIRST_SINCE
        val url = "${Config.Events.SERVER}/${Config.Events.TOPIC}/json?since=$since"
        val c = http.newCall(Request.Builder().url(url).header("Accept", "application/x-ndjson").build())
        call = c
        var any = false
        c.execute().use { res ->
            if (!res.isSuccessful) throw java.io.IOException("HTTP ${res.code}")
            val src = res.body?.source() ?: throw java.io.IOException("gövde yok")
            connected = true
            lastLineAt = System.currentTimeMillis()
            AppLog.log("Olay kapısı bağlandı.")
            while (!src.exhausted()) {
                val line = src.readUtf8Line() ?: break
                lastLineAt = System.currentTimeMillis()
                if (line.isBlank()) continue
                if (handleLine(app, line)) any = true
            }
        }
        return any
    }

    /** ntfy satırı: yalnızca `event=message` olanlar. Son görülen kimlik, kopma sonrası geri alma için saklanır. */
    private fun handleLine(app: Context, line: String): Boolean {
        val o = try { JSONObject(line) } catch (e: Exception) { return false }
        if (o.optString("event") != "message") return false
        val ntfyId = o.optString("id")
        if (ntfyId.isNotBlank()) prefs(app).edit().putString(KEY_SINCE, ntfyId).apply()
        handleRaw(app, o.optString("message"))
        return true
    }

    /** Ham ileti metni → imza doğrulaması → ayıklama (arka plan işçisinde: model çağrısı akışı tıkamasın). */
    fun handleRaw(app: Context, raw: String) {
        val parsed = EventAuth.parse(raw, Config.Events.SECRET, System.currentTimeMillis(), Config.Events.MAX_AGE_MS, Config.Events.MAX_FUTURE_MS)
        when (parsed) {
            is EventAuth.Parsed.Rejected -> {
                rejected++
                AppLog.log("Olay kapısı: ileti reddedildi (${parsed.reason}).")
            }
            is EventAuth.Parsed.Ok -> {
                lastEventAt = System.currentTimeMillis()
                worker.execute {
                    try { EventTriage.process(app, parsed.event) }
                    catch (e: Exception) { AppLog.log("Olay işlenemedi: ${e.message}") }
                }
            }
        }
    }

    /** Sayfa için kısa durum. */
    fun status(): String = when {
        !Config.Events.configured() -> "Kapalı: konu adı ve gizli anahtar derlemede tanımlı değil"
        connected -> "Bağlı"
        thread?.isAlive == true -> "Bağlanıyor" + (if (lastError.isNotBlank()) " (son hata: $lastError)" else "")
        else -> "Durmuş (Bekçi 30 dakikada bir yeniden başlatır)"
    }
}
