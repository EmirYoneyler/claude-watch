package com.emir.watchbttest.usage

import android.util.Base64
import com.emir.watchbttest.Config
import com.emir.watchbttest.ideas.GitHub
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Haftalık özellik karnesi. Yalnızca araç adı ve sayılar içerir; konuşma içeriği, araç girdisi/çıktısı yoktur.
 * [Config.SCOUT_REPO] içindeki `state/usage/claude-watch.json` dosyasına yazılır (repo herkese açıksa dosya da açıktır).
 */
object FeatureReport {

    const val PATH = "state/usage/claude-watch.json"
    private const val HISTORY_WEEKS = 8

    /** Son [days] günün karnesi. Saf fonksiyon: aynı kayıtlardan aynı çıktı. */
    fun build(days: Int = 7, now: Long = System.currentTimeMillis()): JSONObject {
        val counts = FeatureLog.counts(days, now)
        val errors = FeatureLog.errorCounts(days, now)
        val channels = FeatureLog.channelCounts(days, now)
        val known = FeatureLog.knownTools()
        val tools = JSONObject()
        (known + counts.keys).distinct().sorted().forEach {
            tools.put(it, JSONObject().put("calls", counts[it] ?: 0).put("errors", errors[it] ?: 0))
        }
        val unused = JSONArray(known.filter { (counts[it] ?: 0) == 0 }.sorted())
        val top = JSONArray(counts.entries.sortedByDescending { it.value }.take(5).map { it.key })
        return JSONObject()
            .put("generated_at", iso(now))
            .put("window_days", days)
            .put("data_days", FeatureLog.dataDays(now))
            .put("total_calls", counts.values.sum())
            .put("voice_calls", channels[FeatureLog.VOICE] ?: 0)
            .put("text_calls", channels[FeatureLog.TEXT] ?: 0)
            .put("tools", tools)
            .put("unused", unused)
            .put("top", top)
    }

    /** Eski dosyadaki geçmişe bu haftayı ekler (aynı hafta tekrar yazılırsa değiştirir, en fazla 8 hafta). */
    fun merge(existing: JSONObject?, week: JSONObject): JSONObject {
        val history = mutableListOf<JSONObject>()
        existing?.optJSONArray("history")?.let { a -> for (i in 0 until a.length()) history += a.getJSONObject(i) }
        val key = week.optString("generated_at").take(10)
        history.removeAll { it.optString("generated_at").take(10) == key }
        history += week
        val kept = history.takeLast(HISTORY_WEEKS)
        return JSONObject()
            .put("app", "claude-watch")
            .put("note", "Yalnızca araç adı ve sayı; konuşma içeriği yok. Karar için en az 2 haftalık veri (data_days >= 14) bekle.")
            .put("latest", week)
            .put("history", JSONArray(kept))
    }

    /** Karneyi GitHub'a yazar. Arka plan iş parçacığında çağrılır. @return hata mesajı, başarıysa null. */
    fun publish(now: Long = System.currentTimeMillis()): String? {
        if (FeatureLog.dataDays(now) == 0) return "Henüz ölçüm yok; karne yazılmadı."
        val url = "/repos/${Config.SCOUT_REPO}/contents/$PATH"
        val cur = GitHub.request("GET", url)
        var sha: String? = null
        var old: JSONObject? = null
        if (cur.ok) {
            val meta = JSONObject(cur.body)
            sha = meta.optString("sha").ifBlank { null }
            old = try {
                JSONObject(String(Base64.decode(meta.optString("content"), Base64.DEFAULT), Charsets.UTF_8))
            } catch (e: Exception) {
                null
            }
        } else if (cur.code != 404) return "Karne okunamadı (HTTP ${cur.code})."
        val body = merge(old, build(7, now)).toString(2) + "\n"
        val put = JSONObject()
            .put("message", "claude-watch haftalık kullanım karnesi")
            .put("content", Base64.encodeToString(body.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
        sha?.let { put.put("sha", it) }
        val res = GitHub.request("PUT", url, put.toString())
        return if (res.ok) null else "Karne yazılamadı (HTTP ${res.code})."
    }

    private fun iso(t: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(t))
}
