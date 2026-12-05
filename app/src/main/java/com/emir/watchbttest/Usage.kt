package com.emir.watchbttest

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Token kullanımı: her görüşmede API'ye giden ve gelen token'lar toplanır ve yaklaşık maliyet hesaplanır.
 * Sadece telefondaki saat sohbetini sayar; Fikir Avcısı ve görev çözücü aboneliğinden gider, buraya girmez.
 * Fiyatlar Config'te (Haiku 5.5, 100 bin token altı istemler).
 */
object Usage {

    class Delta(
        var input: Long = 0, var cacheWrite: Long = 0, var cacheRead: Long = 0,
        var output: Long = 0, var webSearches: Long = 0, var requests: Long = 0
    ) {
        fun add(o: Delta) {
            input += o.input; cacheWrite += o.cacheWrite; cacheRead += o.cacheRead
            output += o.output; webSearches += o.webSearches; requests += o.requests
        }

        /** Dolar cinsinden yaklaşık maliyet. */
        fun cost(): Double =
            (input * Config.PRICE_INPUT + cacheWrite * Config.PRICE_CACHE_WRITE +
                cacheRead * Config.PRICE_CACHE_READ + output * Config.PRICE_OUTPUT) / 1_000_000.0 +
                webSearches * Config.PRICE_WEB_SEARCH

        val tokens get() = input + cacheWrite + cacheRead + output

        fun toJson(): JSONObject = JSONObject().put("in", input).put("cw", cacheWrite).put("cr", cacheRead)
            .put("out", output).put("web", webSearches).put("req", requests)

        companion object {
            fun from(o: JSONObject) = Delta(
                o.optLong("in"), o.optLong("cw"), o.optLong("cr"), o.optLong("out"), o.optLong("web"), o.optLong("req")
            )

            /** API cevabındaki "usage" nesnesinden. */
            fun fromApi(u: JSONObject?): Delta = if (u == null) Delta() else Delta(
                u.optLong("input_tokens"), u.optLong("cache_creation_input_tokens"), u.optLong("cache_read_input_tokens"),
                u.optLong("output_tokens"),
                u.optJSONObject("server_tool_use")?.optLong("web_search_requests") ?: 0, 1
            )
        }
    }

    private const val MAX_SESSIONS = 200
    private lateinit var prefs: SharedPreferences
    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val current = Delta()
    @Volatile private var sessionStart = 0L

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        appCtx = context.applicationContext
        prefs = context.applicationContext.getSharedPreferences("claude_usage", Context.MODE_PRIVATE)
    }

    private var appCtx: Context? = null

    // ---- Günlük harcama sınırı: geçilince bir kez bildirim ----

    /** Günlük uyarı sınırı (USD); 0 = kapalı. */
    fun dailyBudget(): Double = if (::prefs.isInitialized) prefs.getFloat("budget", 1.0f).toDouble() else 1.0

    fun setDailyBudget(usd: Double) {
        if (!::prefs.isInitialized) return
        prefs.edit().putFloat("budget", usd.toFloat()).remove("budget_warned").apply()
    }

    private fun checkBudget() {
        val ctx = appCtx ?: return
        val limit = dailyBudget()
        if (limit <= 0) return
        val today = dayFmt.format(Date())
        if (prefs.getString("budget_warned", "") == today) return
        val spent = total { isToday(it) }.cost()
        if (spent < limit) return
        prefs.edit().putString("budget_warned", today).apply()
        Notifier.showReply(ctx, "Bugünkü Claude harcaması ${cents(spent)} oldu; günlük sınırın ${cents(limit)}. Sınırı ana ekrandaki Kullanım kartından değiştirebilirsin.")
    }

    /** Ana ekran ve saat için kısa özet: bugün, bu ay, son kayıt. */
    fun todayLine(): String = "Bugün ${cents(total { isToday(it) }.cost())}"

    fun lastEntry(): JSONObject? = sessions().lastOrNull()

    /** ClaudeClient her istekten sonra çağırır (arka plan iş parçacığı). */
    @Synchronized
    fun record(d: Delta) {
        extra.get()?.let { it.add(d); return }
        if (Thread.currentThread() === dreamThread) {
            // Gece "rüya" turunun istekleri görüşmelere karışmasın, ayrı satıra yazılsın
            dream.add(d)
            return
        }
        if (sessionStart == 0L) {
            // Görüşme dışı istek (ör. görüşme özeti): son görüşmenin kaydına ekle
            addToLast(d)
            return
        }
        current.add(d)
    }

    // ---- Tek seferlik işler (ör. çalışma sorusu): her çağrı ayrı satır ----
    private val extra = ThreadLocal<Delta?>()

    /** [block] içinde bu iş parçacığından giden Claude istekleri görüşmeye değil, [label] adlı ayrı satıra yazılır. */
    fun <T> separate(label: String, onDone: ((Delta) -> Unit)? = null, block: () -> T): T {
        if (extra.get() != null) return block() // iç içe çağrı: dıştaki satıra eklenir
        val d = Delta()
        extra.set(d)
        val start = System.currentTimeMillis()
        try {
            return block()
        } finally {
            extra.set(null)
            try { onDone?.invoke(d) } catch (e: Exception) { }
            synchronized(this) {
                if (::prefs.isInitialized && d.requests > 0) {
                    val entry = d.toJson().put("t", start).put("end", System.currentTimeMillis())
                        .put("label", label.take(60)).put("extra", true)
                    save((sessions() + entry).takeLast(MAX_SESSIONS))
                    AppLog.log("$label kullanımı: ${d.tokens} token, ~${cents(d.cost())}")
                }
            }
        }
    }

    // ---- Nöbetler: her nöbetin günlük freni (sayaçlar nöbet kaydında, mantık watches/WatchLogic'te) ----

    /** Bir nöbet günde en çok bu kadar kez kontrol edilir (sayfa okuma + küçük model). */
    const val WATCH_MAX_CHECKS_PER_DAY = 12

    /** Bir nöbetin günlük küçük model token sınırı; aşılınca ertesi güne kadar kontrol edilmez. */
    const val WATCH_MAX_TOKENS_PER_DAY = 40_000L

    // ---- Gece "rüya" turu: ayrı satır ----
    private val dream = Delta()
    @Volatile private var dreamThread: Thread? = null

    /** Çağıran iş parçacığının ClaudeClient isteklerini "rüya" kaydına yazar. */
    @Synchronized
    fun beginDream() {
        dream.input = 0; dream.cacheWrite = 0; dream.cacheRead = 0
        dream.output = 0; dream.webSearches = 0; dream.requests = 0
        dreamThread = Thread.currentThread()
    }

    @Synchronized
    fun endDream() {
        dreamThread = null
        if (!::prefs.isInitialized || dream.requests == 0L) return
        val now = System.currentTimeMillis()
        val entry = dream.toJson().put("t", now).put("end", now).put("label", "🌙 Rüya (gece hafıza turu)").put("dream", true)
        save((sessions() + entry).takeLast(MAX_SESSIONS))
        AppLog.log("Rüya kullanımı: ${dream.tokens} token, ~${cents(dream.cost())}")
    }

    @Synchronized
    fun beginSession() {
        sessionStart = System.currentTimeMillis()
        current.input = 0; current.cacheWrite = 0; current.cacheRead = 0
        current.output = 0; current.webSearches = 0; current.requests = 0
    }

    @Synchronized
    fun endSession(label: String) {
        if (sessionStart == 0L || !::prefs.isInitialized) return
        val entry = current.toJson().put("t", sessionStart).put("end", System.currentTimeMillis())
            .put("label", label.take(60))
        sessionStart = 0L
        if (current.requests == 0L) return
        save((sessions() + entry).takeLast(MAX_SESSIONS))
        AppLog.log("Görüşme kullanımı: ${current.tokens} token, ~${cents(current.cost())}")
    }

    private fun addToLast(d: Delta) {
        if (!::prefs.isInitialized) return
        val list = sessions().toMutableList()
        val idx = list.indexOfLast { !it.optBoolean("dream") && !it.optBoolean("extra") }
        if (idx < 0) return
        val last = list[idx]
        val merged = Delta.from(last).apply { add(d) }
        val obj = merged.toJson().put("t", last.optLong("t")).put("end", last.optLong("end"))
            .put("label", last.optString("label"))
        list[idx] = obj
        save(list)
    }

    fun sessions(): List<JSONObject> {
        if (!::prefs.isInitialized) return emptyList()
        val arr = JSONArray(prefs.getString("sessions", "[]"))
        return List(arr.length()) { arr.getJSONObject(it) }
    }

    fun total(filter: (Long) -> Boolean): Delta {
        val d = Delta()
        sessions().filter { filter(it.optLong("t")) }.forEach { d.add(Delta.from(it)) }
        return d
    }

    /** Bugünkü internet araması sayısı (biten görüşmeler + açık görüşme). */
    @Synchronized
    fun webSearchesToday(): Long {
        val past = if (::prefs.isInitialized) total { isToday(it) }.webSearches else 0L
        return past + (if (sessionStart != 0L) current.webSearches else 0L)
    }

    fun webSearchLimitReached() = webSearchesToday() >= Config.WEB_SEARCH_MAX_PER_DAY

    fun isToday(t: Long) = dayFmt.format(Date(t)) == dayFmt.format(Date())
    fun isThisMonth(t: Long) = dayFmt.format(Date(t)).take(7) == dayFmt.format(Date()).take(7)

    fun cents(usd: Double): String =
        if (usd < 0.01) String.format(Locale.US, "%.2f¢", usd * 100) else String.format(Locale.US, "$%.3f", usd)

    private fun save(list: List<JSONObject>) {
        prefs.edit().putString("sessions", JSONArray(list).toString()).apply()
        try { checkBudget() } catch (e: Exception) { }
    }
}
