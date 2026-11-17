package com.emir.watchbttest.ideas

import android.content.Context
import android.content.SharedPreferences
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.BuildConfig
import com.emir.watchbttest.Config
import com.emir.watchbttest.Notifier
import org.json.JSONArray
import org.json.JSONObject

/**
 * Staj ilanı kutusu: Staj Radarı (EmirYoneyler/staj-radari, Youthall verisi) günlük en iyi ilanları
 * `inbox/internships.json` dosyasına yazar; bu nesne onu Fikir kutusuyla aynı turda okur, yeni ilanlar için
 * tek bir bildirim bırakır. LinkedIn'e hiç dokunulmaz (kazıma yok); LinkedIn için Emir kendi hesabında
 * "Job Alerts" kurar (Staj ilanları sayfasında adımlar yazar).
 *
 * Dosya biçimi: [{"id","title","company","url","source","date","score","reason"}]; yalnızca id ve title zorunludur.
 */
object StajInbox {

    private const val MAX_LOCAL = 60
    private lateinit var prefs: SharedPreferences
    private lateinit var app: Context

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        prefs = app.getSharedPreferences("staj_inbox", Context.MODE_PRIVATE)
    }

    /** Telefondaki ilanlar, en yenisi sonda. */
    fun jobs(): List<JSONObject> {
        if (!::app.isInitialized) return emptyList()
        return parse(prefs.getString("jobs", "[]") ?: "[]")
    }

    val lastCheck: Long get() = if (::app.isInitialized) prefs.getLong("last_check", 0) else 0

    fun remove(id: String) = synchronized(this) {
        val kept = jobs().filter { it.optString("id") != id }
        // Silinen ilan bir daha "yeni" gelmesin: görülenler listesinde kalır
        prefs.edit().putString("jobs", JSONArray(kept).toString()).apply()
    }

    fun clear() {
        prefs.edit().putString("jobs", "[]").apply()
    }

    /** Fikir kutusuyla aynı turda çağrılır (arka plan iş parçacığı); hatayı yutar. */
    fun safeCheck(manual: Boolean) {
        if (!::app.isInitialized) return
        try {
            check(manual)
        } catch (e: Exception) {
            AppLog.log("Staj kutusu okunamadı: ${e.message}")
        }
    }

    /** Araç için: hemen tazele; hata mesajı ya da null. */
    fun refreshNow(): String? = try {
        check(manual = true); null
    } catch (e: Exception) {
        e.message ?: "bilinmeyen hata"
    }

    private fun check(manual: Boolean) {
        if (BuildConfig.GITHUB_TOKEN.isBlank()) return
        val res = GitHub.request("GET", "/repos/${Config.STAJ_REPO}/contents/${Config.STAJ_FILE}", raw = true)
        when {
            res.code == 404 -> throw RuntimeException("Staj Radarı henüz ilan dosyası yazmamış (404) ya da token ${Config.STAJ_REPO} reposunu göremiyor.")
            res.code == 401 -> throw RuntimeException("GitHub token geçersiz (401)")
            !res.ok -> throw RuntimeException("HTTP ${res.code}")
        }
        val remote = parse(res.body)
        val firstRun = !prefs.contains("seen")
        val seen = prefs.getStringSet("seen", emptySet()).orEmpty()
        val m = merge(jobs(), remote, seen)
        prefs.edit()
            .putString("jobs", JSONArray(m.jobs).toString())
            .putStringSet("seen", m.seen)
            .putLong("last_check", System.currentTimeMillis())
            .apply()
        // İlk bağlanmada eski ilanlarla bildirim yağmuru olmasın
        if (firstRun && !manual) { AppLog.log("Staj kutusu bağlandı: ${remote.size} ilan kaydedildi."); return }
        if (m.fresh.isEmpty()) {
            if (manual) AppLog.log("Staj kutusu: yeni ilan yok (toplam ${remote.size}).")
            return
        }
        AppLog.log("Staj kutusu: ${m.fresh.size} yeni ilan.")
        val best = m.fresh.maxByOrNull { it.optDouble("score", 0.0) }!!
        val more = if (m.fresh.size > 1) " (+${m.fresh.size - 1} ilan daha)" else ""
        Notifier.showIdea(
            app, "🎯 Yeni staj ilanı$more",
            "${best.optString("title")}${best.optString("company").let { if (it.isBlank()) "" else " · $it" }}"
        )
    }

    class Merged(val jobs: List<JSONObject>, val seen: Set<String>, val fresh: List<JSONObject>)

    /** Saf birleştirme (test edilir): daha önce görülmemiş kimlikler "yeni"; yerel liste en fazla [MAX_LOCAL]. */
    fun merge(local: List<JSONObject>, remote: List<JSONObject>, seen: Set<String>): Merged {
        val known = seen + local.map { it.optString("id") }
        val fresh = remote.filter { it.optString("id").isNotBlank() && it.optString("id") !in known }
        val byId = LinkedHashMap<String, JSONObject>()
        local.forEach { byId[it.optString("id")] = it }
        fresh.forEach { byId[it.optString("id")] = it }
        val jobs = byId.values.sortedBy { it.optString("date") }.takeLast(MAX_LOCAL)
        return Merged(jobs, known + fresh.map { it.optString("id") }, fresh)
    }

    /** Geçersiz kayıtları (kimliksiz ya da başlıksız) atar. */
    fun parse(text: String): List<JSONObject> {
        val arr = try { JSONArray(text) } catch (e: Exception) { return emptyList() }
        return List(arr.length()) { arr.optJSONObject(it) }
            .filterNotNull()
            .filter { it.optString("id").isNotBlank() && it.optString("title").isNotBlank() }
    }
}
