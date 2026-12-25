package com.emir.watchbttest.ideas

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.CallControl
import com.emir.watchbttest.Config
import com.emir.watchbttest.FakeCallService
import com.emir.watchbttest.Keys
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
        if (Keys.github.isBlank()) {
            AppLog.log("Fikir Avcısı: GitHub anahtarı yok (Ana ekran → Anahtarlar). Fikir kutusu okunamayacak.")
        }
        task = executor().scheduleWithFixedDelay(
            { safeCheck(manual = false) }, 1, Config.IDEA_POLL_MIN.toLong(), TimeUnit.MINUTES
        )
    }

    fun stop() {
        task?.cancel(false)
        task = null
    }

    /** Fikir kutusunu bu iş parçacığında hemen kontrol eder (ekranlar için). */
    fun checkBlocking(context: Context) {
        init(context)
        safeCheck(manual = true)
    }

    fun checkNow(context: Context) {
        init(context)
        executor().execute { safeCheck(manual = true) }
    }

    private fun executor() = executor ?: Executors.newSingleThreadScheduledExecutor().also { executor = it }

    /** Bir iş başlatıldığında 60 dakika boyunca 2 dakikada bir sonuç kutusuna bakar. */
    fun watchJobs() {
        if (!ready) return
        val until = System.currentTimeMillis() + 60 * 60_000L
        watchUntil = maxOf(watchUntil, until)
        if (watchTask != null) return
        watchTask = executor().scheduleWithFixedDelay({
            if (System.currentTimeMillis() > watchUntil) {
                watchTask?.cancel(false); watchTask = null
            } else try {
                checkPrs(manual = false)
            } catch (e: Exception) {
                AppLog.log("Çözüm kutusu okunamadı: ${e.message}")
            }
        }, 2, 2, TimeUnit.MINUTES)
    }

    @Volatile private var watchUntil = 0L
    @Volatile private var watchTask: ScheduledFuture<*>? = null

    /** Araçlar için: sonuç kutusunu hemen tazeler (arka plan iş parçacığında çağrılır). */
    fun refreshJobsNow() = try {
        checkPrs(manual = false)
    } catch (e: Exception) {
        AppLog.log("Çözüm kutusu okunamadı: ${e.message}")
    }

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
        // Aynı turda staj ilanı kutusu da okunur (kendi hatasını yutar)
        StajInbox.init(app)
        StajInbox.safeCheck(manual)
    }

    private fun check(manual: Boolean) {
        val token = Keys.github
        if (token.isBlank()) {
            if (manual) AppLog.log("Fikir Avcısı: GitHub anahtarı yok (Ana ekran → Anahtarlar).")
            return
        }
        try {
            checkPrs(manual)
        } catch (e: Exception) {
            AppLog.log("Çözüm kutusu okunamadı: ${e.message}")
        }
        val remote = fetchInbox(token)
        prefs.edit().putLong("last_check", System.currentTimeMillis()).apply()

        val firstRun = !prefs.contains("ideas")
        val local = ideas().associateBy { it.optString("id") }.toMutableMap()
        // Uzak listede gördüğümüz tüm kimlikler: yerel liste kırpılsa da eski fikirler "yeni" sayılmasın
        val seenBefore = prefs.getStringSet("seen_idea_ids", null)
        val fresh = remote.filter { it.optString("id") !in local && (seenBefore == null || it.optString("id") !in seenBefore) }
        prefs.edit().putStringSet("seen_idea_ids", remote.map { it.optString("id") }.toSet()).apply()
        if (seenBefore == null && !firstRun) {
            // Bu sürüme ilk geçiş: kırpılmış eski fikirleri sessizce kaydet, bildirim yağdırma
            fresh.forEach { it.put("status", "old"); local[it.optString("id")] = it }
            prefs.edit().putString("ideas", JSONArray(local.values.sortedBy { it.optString("created_at") }.takeLast(MAX_LOCAL)).toString()).apply()
            return
        }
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
        if (idea.optString("_kind") == "pr") return notifyPr(idea)
        if (idea.optString("_kind") == "callback") {
            Notifier.showIdea(app, "📞 Claude seni aradı", "İstediğin geri arama: ${idea.optString("title")}. Uygulamadan 'beni ara' diyebilirsin.")
            return
        }
        if (idea.optString("_kind") == "event") {
            Notifier.showEvent(app, idea.optString("source"), idea.optString("text").ifBlank { idea.optString("type") })
            return
        }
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
        // Konu, arama çalmadan diske yazılır: Emir reddederse ya da uygulama arada kapanırsa da geri döndüğünde bilinsin
        prefs.edit().putString("missed_idea", idea.toString()).putLong("missed_at", System.currentTimeMillis()).apply()
        val reason = when (idea.optString("_kind")) {
            "pr" -> "biten iş: " + idea.optString("title")
            "callback" -> "istediğin geri arama: " + idea.optString("title")
            "event" -> "olay kapısı: " + idea.optString("source")
            else -> "fikir: " + idea.optString("title")
        }
        if (!CallControl.startClaudeCall(app, reason, idea.optString("_kind").ifBlank { "idea" })) {
            pendingPitch = null
            notify(idea)
            return
        }
        val today = dayFmt.format(Date())
        // Test aramaları günlük sınırdan düşmez
        if (!test) prefs.edit().putString("calls_day", today).putInt("calls_count", callsToday() + 1).apply()
        AppLog.log("Aranıyor: ${idea.optString("title").ifBlank { idea.optString("repo") }}")
        // Açılmazsa cevapsız say ve bildirim bırak
        main.postDelayed({
            val c = FakeCallService.current
            if (c != null && !VoiceSession.active) {
                c.missed()
                // Geri döndüğünde neden aradığını hatırlasın (uygulama yeniden başlasa da kalsın)
                prefs.edit().putString("missed_idea", idea.toString()).putLong("missed_at", System.currentTimeMillis()).apply()
                notify(idea)
                AppLog.log("Fikir araması cevapsız kaldı; bildirim gönderildi.")
            }
        }, Config.IDEA_RING_SECONDS * 1000L)
    }

    /** Sohbet başlarken çağrılır: anlatılacak bir fikir varsa onu verir ve kuyruktan çıkarır. */
    /** Arama açılmadı: bekleyen anlatım "kaçırılan" olur; Emir geri döndüğünde Claude önce neden aradığını söyler. */
    fun markUnanswered() {
        pendingPitch = null
    }

    fun takePitch(): JSONObject? {
        val p = pendingPitch ?: missedPitch() ?: return null
        pendingPitch = null
        prefs.edit().remove("missed_idea").remove("missed_at").apply()
        if (System.currentTimeMillis() - p.second > 2 * 3_600_000L) return null
        if (p.first.optString("_kind") == "pr") updatePr(p.first.optString("id")) { it.put("heard", true) }
        else update(p.first.optString("id")) { it.put("status", "heard") }
        return p.first
    }

    /** Son 6 saatte açılmayan arama: Emir geri döndüğünde onu anlat. */
    private fun missedPitch(): Pair<JSONObject, Long>? {
        val at = prefs.getLong("missed_at", 0L)
        val raw = prefs.getString("missed_idea", null) ?: return null
        if (System.currentTimeMillis() - at > 6 * 3_600_000L) return null
        // Arama hiç açılmadıysa (kayıt hâlâ duruyorsa) Emir geri döndüğünde "seni şu yüzden aramıştım" denir
        return try { JSONObject(raw).put("_missed", true) to System.currentTimeMillis() } catch (e: Exception) { null }
    }

    /** Hafıza için: bugünkü son cevapsız aramanın konusu (Claude "neden aradın" sorusuna cevap verebilsin). */
    fun lastMissedNote(): String? {
        val at = prefs.getLong("missed_at", 0L)
        val raw = prefs.getString("missed_idea", null) ?: return null
        if (System.currentTimeMillis() - at > 24 * 3_600_000L) return null
        val i = try { JSONObject(raw) } catch (e: Exception) { return null }
        val t = SimpleDateFormat("HH:mm", Locale("tr", "TR")).format(Date(at))
        return "$t'de Emir'i şu konu için aradın ama açmadı: '${i.optString("title")}'" +
            when (i.optString("_kind")) {
                "pr" -> " (biten arka plan işi)"
                "callback" -> " (Emir'in istediği geri arama)"
                else -> " (Fikir Avcısı fikri, puan ${i.optDouble("score")})"
            }
    }

    /** Claude'a verilen gizli açılış mesajı: fikri kendi ağzından anlatsın. */
    fun pitchPrompt(idea: JSONObject): String {
        val base = when (idea.optString("_kind")) {
            "pr" -> prPrompt(idea)
            "event" -> com.emir.watchbttest.events.EventTriage.callPrompt(
                idea.optString("source"), idea.optString("type"), idea.optString("text"),
                if (idea.has("score")) idea.optDouble("score") else null
            )
            "callback" -> "[Asistan: Emir senden onu bu saatte aramanı istemişti. Konu: '${idea.optString("title")}'. " +
                "Kısaca 'İstediğin gibi aradım' de, konuyu bir cümleyle hatırlat ve ne yapmak istediğini sor.]"
            else -> ideaPrompt(idea)
        }
        return if (idea.optBoolean("_missed"))
            "[Not: Emir'i bunun için daha önce aradın, açamadı; şimdi o geri döndü. Önce 'Seni az önce şu yüzden aramıştım' " +
                "diye kısaca söyle, sonra devam et.] " + base
        else base
    }

    private fun ideaPrompt(idea: JSONObject): String =
        if (idea.optString("kind") == "brainstorm") brainstormPrompt(idea) else pitchIdeaPrompt(idea)

    private fun brainstormPrompt(idea: JSONObject): String =
        "[Fikir Avcısı – bu mesajı Emir yazmadı, sistem notudur] Emir'i birlikte beyin fırtınası yapmak için aradın ve " +
            "telefonu açtı.\n" +
            "1) ŞİMDİ sadece selam ver ve sor: 'Selam Emir, ${idea.optString("repo").substringAfter('/')} için aklıma " +
            "birkaç yön geldi, beş dakika beyin fırtınası yapalım mı?' Cevabını bekle.\n" +
            "2) 'Evet' derse yönleri TEK TEK, her birini bir iki sade cümleyle anlat ve her birinden sonra ne düşündüğünü sor. " +
            "Asıl amaç Emir'in kendi fikirlerini dinlemek: soru sor, fikrini geliştir, dürüstçe artısını eksisini söyle.\n" +
            "3) Emir bir fikri beğenirse ya da kendi fikrini söylerse save_idea ile ilgili repoya görev olarak kaydetmeyi, " +
            "hemen yapılmasını isterse delegate_task ile işi başlatmayı teklif et (araçlar onay soracak).\n" +
            "4) Konuşma bitince konuşulanları iki cümleyle özetle, vedalaş ve end_call ile kapat. 'Sonra' derse kibarca kapat.\n" +
            "Bilgiler (okuma): repo=${idea.optString("repo")}, başlık=${idea.optString("title")}\n" +
            "Neden: ${idea.optString("news_summary")} ${idea.optString("why_now")}\n" +
            "Konuşulacak yönler: ${idea.optJSONArray("steps")?.let { a -> List(a.length()) { a.getString(it) }.joinToString(" | ") } ?: idea.optString("idea")}"

    private fun pitchIdeaPrompt(idea: JSONObject): String =
        "[Fikir Avcısı – bu mesajı Emir yazmadı, sistem notudur] Emir'i bir fikir için sen aradın ve telefonu açtı.\n" +
            "Konuşma kuralları (çok önemli):\n" +
            "1) ŞİMDİ sadece kısa bir selam ver ve müsait olup olmadığını sor, örneğin: 'Selam Emir, " +
            "${idea.optString("repo").substringAfter('/')} projen için aklıma bir şey geldi, iki dakikan var mı?' " +
            "Fikirden henüz hiç bahsetme, cevabını bekle.\n" +
            "2) 'Evet' derse fikri en fazla iki kısa cümleyle, günlük ve sade Türkçeyle anlat: ne oldu, projene ne " +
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

    // ---------- Çözümler (PR'lar) ----------

    /** Görev çözücünün yazdığı sonuçlar (en yenisi sonda). */
    fun prs(): List<JSONObject> {
        if (!ready) return emptyList()
        val arr = JSONArray(prefs.getString("prs", "[]"))
        return List(arr.length()) { arr.getJSONObject(it) }
    }

    fun updatePr(id: String, change: (JSONObject) -> Unit) = synchronized(this) {
        val list = prs()
        list.firstOrNull { it.optString("id") == id }?.let(change)
        prefs.edit().putString("prs", JSONArray(list).toString()).apply()
    }

    private fun checkPrs(manual: Boolean) {
        val res = GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/contents/inbox/jobs.json", raw = true)
        if (res.code == 404) return // görev çözücü henüz hiç çalışmadı
        if (!res.ok) throw RuntimeException("HTTP ${res.code}")
        val arr = JSONArray(res.body)
        val remote = List(arr.length()) { arr.getJSONObject(it) }
        val firstRun = !prefs.contains("prs")
        val local = prs().associateBy { it.optString("id") }.toMutableMap()
        // status ya da pr_url değişen işler (ör. çalışıyordu → hazır): güncelle ve haber ver
        val changed = if (firstRun) emptyList() else remote.filter { r ->
            local[r.optString("id")]?.let { l ->
                l.optString("status") != r.optString("status") || l.optString("pr_url") != r.optString("pr_url")
            } ?: false
        }
        changed.forEach { r ->
            local[r.optString("id")]?.let { l ->
                listOf("status", "pr_url", "pr_number", "summary", "question", "options", "parent_id", "screenshot").forEach { k -> if (r.has(k)) l.put(k, r.get(k)) }
            }
            if (r.optString("status") == "question") {
                // Takılan iş soru bıraktı: mümkünse ara, olmazsa bildirim gönder
                local[r.optString("id")]?.let { l ->
                    l.put("_kind", "pr").put("heard", false)
                    // Web eli: soruya eşlik eden ekran görüntüsü saate gitsin
                    if (com.emir.watchbttest.tools.WebJobs.isWeb(l)) {
                        kotlin.concurrent.thread(name = "web-shot") { com.emir.watchbttest.tools.WebJobs.sendShotToWatch(app, l) }
                    }
                    // Mühür sorusu (issue 77): saatte kısa kart; sıradan sorudan ayrı, uyarı tonuyla anlatılır
                    if (isSealQuestion(l)) {
                        try { com.emir.watchbttest.WatchLink.status("🔒 Mühür: ${repoName(l)} ajan dosyası değişmiş, telefonu aç") } catch (e: Exception) { AppLog.log("Mühür kartı gitmedi: ${e.message}") }
                    }
                    if (canCallForJob()) main.post { callAbout(l, test = true) } else notifyPr(r)
                }
            } else if (r.optString("status") !in setOf("answered", "expired")) notifyPr(r)
        }
        val seenJobs = prefs.getStringSet("seen_job_ids", null)
        val fresh = remote.filter { it.optString("id") !in local && (seenJobs == null || it.optString("id") !in seenJobs) }
        prefs.edit().putStringSet("seen_job_ids", remote.map { it.optString("id") }.toSet()).apply()
        val silent = firstRun || seenJobs == null
        fresh.forEach { it.put("_kind", "pr").put("heard", silent); local[it.optString("id")] = it }
        expireQuestions(local.values)
        prefs.edit().putString(
            "prs", JSONArray(local.values.sortedBy { it.optString("created_at") }.takeLast(MAX_LOCAL)).toString()
        ).apply()
        // Pano widget'ı: bir işin durumu değiştiyse ya da yeni iş geldiyse hemen tazele
        if (changed.isNotEmpty() || (fresh.isNotEmpty() && !silent)) com.emir.watchbttest.widgets.Panel.refreshNow(app)
        if (silent || fresh.isEmpty()) {
            if (manual) AppLog.log("Çözüm kutusu: yeni sonuç yok.")
            return
        }
        AppLog.log("Çözüm kutusu: ${fresh.size} yeni sonuç.")
        // Emir'in kendi istediği işlerin sonucu için günlük arama sınırı uygulanmaz (sadece gece saatleri)
        val ready = fresh.lastOrNull { !it.optBoolean("expired") }
        val call = ready != null && canCallForJob()
        // Rapor linki her durumda bildirim olarak gelsin; kod işinde arama yapılıyorsa bildirim gerekmez
        fresh.forEach { if (!(call && it === ready && it.optString("report_path").isBlank())) notifyPr(it) }
        if (call) main.post { callAbout(ready!!, test = true) }
    }

    private fun canCallForJob(): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h in Config.JOB_CALL_FROM until Config.JOB_CALL_TO && !VoiceSession.active && FakeCallService.current == null
    }

    /** Ajan dosyası mührü sorusu mu? (laptop-runner/agent_seal.py bu etiketle başlatır.) */
    const val SEAL_MARK = "MÜHÜR SORUSU"
    fun isSealQuestion(job: JSONObject): Boolean =
        job.optString("status") == "question" && job.optString("question").trimStart().startsWith(SEAL_MARK)

    private fun repoName(pr: JSONObject) = pr.optString("repo").substringAfter('/').ifBlank { pr.optString("title").take(40) }

    private fun notifyPr(pr: JSONObject) {
        val name = repoName(pr)
        // Rapor yazmış her iş rapor bildirimi alsın (eskiden "değişiklik yok" diye gömülüyordu)
        val st = if (pr.optString("report_path").isNotBlank() && pr.optString("status") == "nochange") "report" else pr.optString("status")
        val title = when (st) {
            "ready" -> "✅ $name: çözüm hazır"
            "report" -> "📄 Rapor hazır: $name"
            "nochange" -> "ℹ️ $name: değişiklik gerekmedi"
            "question" -> if (isSealQuestion(pr)) "🔒 $name: ajan dosyası değişmiş" else "❓ $name: sana bir sorum var"
            else -> "⚠️ $name: iş tamamlanamadı"
        }
        val hint = when (st) {
            "ready" -> "\n\nSesli anlatım için Claude'u ara ve \"anlat\" de; kısa geçmek ya da birleştirmek için \"çözümü birleştir\" de."
            "report" -> "\n\nRaporu okumak için dokun."
            "question" -> "\n\nSesle cevaplamak için Claude'u ara."
            else -> ""
        }
        val path = pr.optString("report_path")
        Notifier.showIdea(
            app, title,
            (if (pr.optString("status") == "question") questionText(pr) else pr.optString("summary")) + hint,
            if (path.isNotBlank()) com.emir.watchbttest.ReportActivity.intent(app, path, pr.optString("title")) else null
        )
    }

    private fun prPrompt(pr: JSONObject): String = when (pr.optString("status")) {
        "ready" -> codePrompt(pr)
        "question" -> questionPrompt(pr)
        else -> reportPrompt(pr)
    }

    /** Cevap gelmeyen soru işi bu kadar saat sonra kendiliğinden kapanır. */
    const val QUESTION_TTL_HOURS = 6L

    fun questionOptions(job: JSONObject): List<String> =
        job.optJSONArray("options")?.let { a -> List(a.length()) { a.optString(it) }.filter { it.isNotBlank() }.take(2) }
            ?: emptyList()

    private fun questionText(job: JSONObject): String {
        val opts = questionOptions(job)
        return job.optString("question") + if (opts.isEmpty()) "" else "\nSeçenekler: " + opts.joinToString(" / ")
    }

    /** Cevabı gelmeyen eski soru işlerini yerelde kapatır; bir daha aranmaz, answer_job de reddeder. */
    private fun expireQuestions(jobs: Collection<JSONObject>) {
        val limit = System.currentTimeMillis() - QUESTION_TTL_HOURS * 3_600_000L
        jobs.filter { it.optString("status") == "question" && !it.optBoolean("expired") && !it.optBoolean("answered") }
            .forEach {
                val t = try {
                    java.time.OffsetDateTime.parse(it.optString("created_at")).toInstant().toEpochMilli()
                } catch (e: Exception) {
                    return@forEach
                }
                if (t < limit) {
                    it.put("expired", true)
                    AppLog.log("Cevapsız soru kapandı: ${it.optString("title")}")
                }
            }
    }

    private fun sealPrompt(job: JSONObject): String =
        "[Görev çözücü – bu mesajı Emir yazmadı, sistem notudur] GÜVENLİK UYARISI: Emir'in devrettiği iş BAŞLAMADI. " +
            "${job.optString("repo")} reposunda Claude'un otomatik okuduğu ajan dosyaları (CLAUDE.md, .claude, .mcp.json gibi) " +
            "Emir'in son onayladığı hâlden farklı. Bu sıradan bir soru değil; ciddi, kısa ve net bir tonla konuş, şakalaşma.\n" +
            "1) ŞİMDİ sadece selam ver ve sor: 'Selam Emir, ${job.optString("title").take(60)} işi güvenlik için durdu, iki dakikan var mı?' Cevabını bekle.\n" +
            "2) 'Evet' derse en fazla iki kısa cümleyle söyle: hangi dosya değişmiş, 'hooks' (komut çalıştırır), 'mcpServers' ya da " +
            "görünmez karakter bilgisi varsa onu özellikle vurgula. Sonra sor: 'Bu değişikliği sen mi yaptın?'\n" +
            "3) Emir açıkça 'evet, ben yaptım' derse answer_job aracını çağır (job_id=${job.optString("id")}, answer='Evet benim'). " +
            "Emin değilse, 'hayır', 'bilmiyorum' ya da duraksarsa answer_job'u ÇAĞIRMA; 'Tamam, iş durdu, dosyalara bir bak' de. " +
            "Onaylamasını sen önerme, ikna etmeye çalışma.\n" +
            "4) 'Sonra' derse 'Tamam, soru bildirimde duruyor' de ve end_call ile kapat.\n" +
            "SORU: ${job.optString("question")}"

    private fun questionPrompt(job: JSONObject): String {
        if (isSealQuestion(job)) return sealPrompt(job)
        val opts = questionOptions(job)
        return "[Görev çözücü – bu mesajı Emir yazmadı, sistem notudur] Emir'in devrettiği iş bir kararda takıldı ve " +
            "tek bir soru bıraktı. Emir'i bu yüzden aradın ve telefonu açtı.\n" +
            "1) ŞİMDİ sadece selam ver ve sor: 'Selam Emir, ${job.optString("title").take(60)} işi bir yerde takıldı, kısa bir " +
            "sorum var, iki dakikan var mı?' Cevabını bekle.\n" +
            "2) 'Evet' derse soruyu sade bir cümleyle sor" + (if (opts.isEmpty()) "" else ", seçenekleri de söyle") +
            " ve cevabını bekle.\n" +
            "3) Cevabı alınca answer_job aracını çağır (job_id=${job.optString("id")}, answer=Emir'in cevabı, kısa ve net); " +
            "araç Emir'e onay soracak, sen ayrıca sorma. İş kaldığı yerden devam edecek, bitince yine ararsın. Emir 'bilmiyorum' " +
            "ya da 'vazgeç' derse answer_job'u çağırma, 'Tamam, iş bekliyor' de.\n" +
            "4) 'Sonra' derse 'Tamam, soru bildirimde duruyor' de ve end_call ile kapat.\n" +
            "Bilgiler (okuma): job_id=${job.optString("id")}, istek=${job.optString("task").take(400)}\n" +
            (if (com.emir.watchbttest.tools.WebJobs.isWeb(job)) "Not: Bu bir web eli işi; sorunun ekran görüntüsü saate gönderildi, Emir'e 'saatte ekran görüntüsü var' de. " +
                "Emir açıkça 'evet' demedikçe son tıkın yapılmasına izin verme (answer_job'a 'hayır, tıklama' yaz).\n" else "") +
            "SORU: ${job.optString("question")}" + (if (opts.isEmpty()) "" else "\nSEÇENEKLER: ${opts.joinToString(" | ")}")
    }

    private fun reportPrompt(job: JSONObject): String =
        "[Asistan – bu mesajı Emir yazmadı, sistem notudur] Emir'in daha önce istediği iş bitti, bu yüzden onu aradın " +
            "ve telefonu açtı.\n" +
            "1) ŞİMDİ sadece selam ver ve sor: 'Selam Emir, istediğin ${job.optString("title")} işi bitti, iki dakikan var mı?' " +
            "Başka bir şey söyleme, cevabını bekle.\n" +
            "2) 'Evet' derse sonucu aşağıdaki özetten en fazla iki kısa, sade cümleyle anlat. Ayrıntı sorarsa read_report " +
            "aracıyla raporu oku ve sorusunu cevapla. Raporun tamamının telefona bildirim olarak geldiğini, dokununca uygulamada açılacağını söyle.\n" +
            "3) 'Sonra' derse 'Tamam, rapor bildirimde duruyor' de ve end_call ile kapat.\n" +
            "İşin sonucu: ${when (job.optString("status")) {
                "report" -> "rapor hazırlandı"
                "nochange" -> "iş yapıldı ama kodda değişiklik gerekmedi ya da yapılamadı; nedenini özetten anlat"
                else -> "iş tamamlanamadı; nedenini özetten anlat ve ne yapılabileceğini söyle"
            }}.\n" +
            "Bilgiler (okuma): job_id=${job.optString("id")}, istek=${job.optString("task").take(400)}\n" +
            "Özet: ${job.optString("summary")}"

    private fun codePrompt(pr: JSONObject): String =
        "[Görev çözücü – bu mesajı Emir yazmadı, sistem notudur] Emir'i, onayladığı bir görevin çözümü hazır olduğu için " +
            "aradın ve telefonu açtı.\n" +
            "1) ŞİMDİ sadece selam ver ve sor: 'Selam Emir, ${pr.optString("repo").substringAfter('/')} projesindeki " +
            "görevin hazır, iki dakikan var mı?' Başka bir şey söyleme, cevabını bekle.\n" +
            "2) 'Evet' derse ne yaptığını aşağıdaki özetten en fazla iki kısa, sade cümleyle söyle, sonra 'Bir dakikalık anlatımı " +
            "dinlemek ister misin, yoksa kısa mı geçelim?' diye sor. Dinlemek isterse explain_job aracını kullan ve aracın " +
            "verdiği talimatı izle (anlatım, tek soru, cevabın değerlendirmesi); kısa geç derse explain_job'u short=true " +
            "ile çağır ve 'Birleştireyim mi?' diye sor.\n" +
            "3) 'Evet' ya da 'birleştir' derse merge_pull_request aracını kullan; araç Emir'e onay soracak, sen ayrıca sorma. " +
            "Sonucu bir cümleyle söyle.\n" +
            "4) 'Hayır', 'sonra' ya da 'bakacağım' derse 'Tamam, GitHub'da duruyor' de ve end_call ile kapat.\n" +
            "Bilgiler (okuma, sadece anlamak için): repo=${pr.optString("repo")}, pr_number=${pr.optInt("pr_number")}, " +
            "issue=${pr.optInt("issue")}, link=${pr.optString("pr_url")}\nÖzet: ${pr.optString("summary")}"

    private const val MAX_LOCAL = 80
}
