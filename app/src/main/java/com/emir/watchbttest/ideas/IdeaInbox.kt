package com.emir.watchbttest.ideas

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.BuildConfig
import com.emir.watchbttest.CallControl
import com.emir.watchbttest.Config
import com.emir.watchbttest.FakeCallService
import com.emir.watchbttest.Notifier
import com.emir.watchbttest.VoiceSession
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Fikir kutusu: GitHub Actions'ta çalışan Fikir Avcısı'nın yazdığı inbox/ideas.json
 * dosyasını düzenli aralıklarla okur.
 *
 *  - priority = "call"   -> uygun saatteyse ve günlük sınır dolmadıysa Claude seni arar,
 *                           açınca fikri kendisi anlatır. Açmazsan bildirim olarak kalır.
 *  - priority = "notify" -> saate bildirim düşer; sonra "son fikirler neydi" diye sorabilirsin.
 */
object IdeaInbox {

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private val main = Handler(Looper.getMainLooper())
    private var executor: ScheduledExecutorService? = null
    private var task: ScheduledFuture<*>? = null
    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    /** Arama açılınca anlatılacak fikir (2 saat geçerli). */
    @Volatile
    private var pendingPitch: Pair<JSONObject, Long>? = null

    val ready get() = ::app.isInitialized

    fun init(context: Context) {
        if (ready) return
        app = context.applicationContext
        prefs = app.getSharedPreferences("idea_inbox", Context.MODE_PRIVATE)
    }

    fun start(context: Context) {
        init(context)
        if (task != null) return
        if (BuildConfig.GITHUB_TOKEN.isBlank()) {
            AppLog.log("Fikir Avcısı: GITHUB_TOKEN boş (local.properties). Fikir kutusu okunamayacak.")
        }
        task = executor().scheduleWithFixedDelay(
            { safeCheck(manual = false) }, 1, Config.IDEA_POLL_MIN.toLong(), TimeUnit.MINUTES
        )
    }

    fun stop() {
        task?.cancel(false)
        task = null
    }

    fun checkNow(context: Context) {
        init(context)
        executor().execute { safeCheck(manual = true) }
    }

    private fun executor() = executor ?: Executors.newSingleThreadScheduledExecutor().also { executor = it }

    // ---------- Fikirler ----------

    /** Telefonda saklanan son fikirler (en yenisi sonda). */
    fun ideas(): List<JSONObject> {
        if (!ready) return emptyList()
        val arr = JSONArray(prefs.getString("ideas", "[]"))
        return List(arr.length()) { arr.getJSONObject(it) }
    }

    fun find(id: String): JSONObject? = ideas().lastOrNull { it.optString("id") == id }

    fun update(id: String, change: (JSONObject) -> Unit) = synchronized(this) {
        val list = ideas()
        list.firstOrNull { it.optString("id") == id }?.let(change)
        prefs.edit().putString("ideas", JSONArray(list).toString()).apply()
    }

    fun callsToday(): Int =
        if (prefs.getString("calls_day", "") == dayFmt.format(Date())) prefs.getInt("calls_count", 0) else 0

    val lastCheck: Long get() = if (ready) prefs.getLong("last_check", 0) else 0

    private fun safeCheck(manual: Boolean) {
        try {
            check(manual)
        } catch (e: Exception) {
            AppLog.log("Fikir kutusu okunamadı: ${e.message}")
        }
    }

    private fun check(manual: Boolean) {
        val token = BuildConfig.GITHUB_TOKEN
        if (token.isBlank()) {
            if (manual) AppLog.log("Fikir Avcısı: GITHUB_TOKEN boş.")
            return
        }
        val remote = fetchInbox(token)
        prefs.edit().putLong("last_check", System.currentTimeMillis()).apply()

        val firstRun = !prefs.contains("ideas")
        val local = ideas().associateBy { it.optString("id") }.toMutableMap()
        val fresh = remote.filter { it.optString("id") !in local }
        fresh.forEach { idea ->
            idea.put("status", "new")
            local[idea.optString("id")] = idea
        }
        val merged = local.values.sortedBy { it.optString("created_at") }.takeLast(MAX_LOCAL)
        prefs.edit().putString("ideas", JSONArray(merged).toString()).apply()

        if (firstRun && !manual) {
            // İlk açılışta eski fikirlerle arama/bildirim yağmuru olmasın
            fresh.forEach { update(it.optString("id")) { o -> o.put("status", "old") } }
            AppLog.log("Fikir Avcısı bağlandı: ${remote.size} eski fikir kaydedildi.")
            return
        }
        if (fresh.isEmpty()) {
            if (manual) AppLog.log("Fikir kutusu: yeni fikir yok (toplam ${remote.size}).")
            return
        }
        AppLog.log("Fikir kutusu: ${fresh.size} yeni fikir.")

        val best = fresh.filter { it.optString("priority") == "call" }.maxByOrNull { it.optDouble("score") }
        fresh.forEach { idea ->
            if (idea === best && canCallNow()) return@forEach
            notify(idea)
        }
        if (best != null) {
            if (canCallNow()) main.post { callAbout(best) }
            else AppLog.log("Fikir araması şimdi yapılmadı (saat ya da günlük sınır); bildirim gönderildi.")
        }
    }

    private fun fetchInbox(token: String): List<JSONObject> {
        val url = "https://api.github.com/repos/${Config.SCOUT_REPO}/contents/inbox/ideas.json"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github.raw+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        try {
            val code = conn.responseCode
            if (code == 404) throw RuntimeException("${Config.SCOUT_REPO} ya da inbox/ideas.json bulunamadı (404). Token bu repoyu görebiliyor mu?")
            if (code == 401) throw RuntimeException("GitHub token geçersiz (401)")
            if (code !in 200..299) throw RuntimeException("HTTP $code")
            val arr = JSONArray(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            return List(arr.length()) { arr.getJSONObject(it) }
        } finally {
            conn.disconnect()
        }
    }

    private fun notify(idea: JSONObject) {
        val score = idea.optDouble("score").toInt()
        Notifier.showIdea(
            app,
            "💡 ${idea.optString("repo").substringAfter('/')}: ${idea.optString("title")}",
            "${idea.optString("idea")}\n\nHaber: ${idea.optString("news_title")} ($score/10)"
        )
    }

    // ---------- Arama ----------

    private fun canCallNow(): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h in Config.IDEA_CALL_FROM until Config.IDEA_CALL_TO &&
            callsToday() < Config.IDEA_MAX_CALLS_PER_DAY &&
            !VoiceSession.active && FakeCallService.current == null
    }

    /** Fikri anlatmak için Claude seni arar. Test butonu da bunu kullanır. */
    fun callAbout(idea: JSONObject, test: Boolean = false) {
        pendingPitch = idea to System.currentTimeMillis()
        if (!CallControl.startClaudeCall(app)) {
            pendingPitch = null
            notify(idea)
            return
        }
        val today = dayFmt.format(Date())
        // Test aramaları günlük sınırdan düşmez
        if (!test) prefs.edit().putString("calls_day", today).putInt("calls_count", callsToday() + 1).apply()
        AppLog.log("Fikir için aranıyor: ${idea.optString("title")}")
        // Açılmazsa cevapsız say ve bildirim bırak
        main.postDelayed({
            val c = FakeCallService.current
            if (c != null && !VoiceSession.active) {
                c.missed()
                notify(idea)
                AppLog.log("Fikir araması cevapsız kaldı; bildirim gönderildi.")
            }
        }, Config.IDEA_RING_SECONDS * 1000L)
    }

    /** Sohbet başlarken çağrılır: anlatılacak bir fikir varsa onu verir ve kuyruktan çıkarır. */
    fun takePitch(): JSONObject? {
        val p = pendingPitch ?: return null
        pendingPitch = null
        if (System.currentTimeMillis() - p.second > 2 * 3_600_000L) return null
        update(p.first.optString("id")) { it.put("status", "heard") }
        return p.first
    }

    /** Claude'a verilen gizli açılış mesajı: fikri kendi ağzından anlatsın. */
    fun pitchPrompt(idea: JSONObject): String =
        "[Fikir Avcısı – bu mesajı Emir yazmadı, sistem notudur] Emir'i bir fikir için sen aradın ve telefonu açtı.\n" +
            "Konuşma kuralları (çok önemli):\n" +
            "1) ŞİMDİ sadece kısa bir selam ver ve müsait olup olmadığını sor, örneğin: 'Selam Emir, " +
            "${idea.optString("repo").substringAfter('/')} projen için aklıma bir şey geldi, iki dakikan var mı?' " +
            "Fikirden henüz hiç bahsetme, cevabını bekle.\n" +
            "2) 'Evet' derse fikri en fazla üç kısa cümleyle, günlük ve sade Türkçeyle anlat: ne oldu, projene ne " +
            "kazandırır, ne kadar sürer. Teknik terim, sürüm numarası, kısaltma kullanma; zorunluysa ne demek olduğunu " +
            "birkaç kelimeyle söyle. Sonra 'Yapalım mı?' diye sor.\n" +
            "3) 'Kısa kes' derse tek cümleyle söyle. Ayrıntı isterse adımları yine sade dille, birer cümleyle anlat.\n" +
            "4) 'Hayır', 'müsait değilim', 'sonra' derse 'Tamam, not aldım, sonra konuşuruz' de ve end_call ile kapat.\n" +
            "5) 'Yapalım' ya da 'evet' derse create_github_issue aracını kullan; araç Emir'e sesli onay soracak, " +
            "onayı sen ayrıca sorma. Bittiğinde ne yaptığını bir cümleyle söyle ve başka bir şey isteyip istemediğini sor.\n" +
            "Fikir bilgileri (bunları okuma, sadece anlamak için):\n" +
            "Fikir kimliği: ${idea.optString("id")}\n" +
            "Repo: ${idea.optString("repo")}\nBaşlık: ${idea.optString("title")}\n" +
            "Haber: ${idea.optString("news_title")} (${idea.optString("news_source")}) — ${idea.optString("news_summary")}\n" +
            "Fikir: ${idea.optString("idea")}\nNeden şimdi: ${idea.optString("why_now")}\n" +
            "Adımlar: ${idea.optJSONArray("steps")?.let { a -> List(a.length()) { a.getString(it) }.joinToString("; ") } ?: "-"}\n" +
            "Efor: ${idea.optString("effort")}\nRiskler: ${idea.optString("risks")}\n" +
            "Puan: ${idea.optDouble("score")}/10"

    private const val MAX_LOCAL = 40
}
