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
        var output: Long = 0, var webSearches: Long = 0, var requests: Long = 0,
        /** Bu token'ların ait olduğu model (yalnızca tek modelli parçalar için anlamlı). */
        var model: String = Config.MODEL_FAST,
        /** Dolar cinsinden maliyet; farklı modellerin toplamı da doğru kalsın diye token'lardan değil buradan okunur. */
        var usd: Double = 0.0
    ) {
        /** Eksiksiz toplama: token'lar ve (modele göre hesaplanmış) maliyet birlikte eklenir. */
        fun add(o: Delta) {
            input += o.input; cacheWrite += o.cacheWrite; cacheRead += o.cacheRead
            output += o.output; webSearches += o.webSearches; requests += o.requests
            usd += o.usd
        }

        /** Token'ları [model] fiyatıyla dolara çevirir (tek modelli parça için). */
        fun priced(): Double {
            val p = Config.price(model)
            return (input * p.input + cacheWrite * p.cacheWrite + cacheRead * p.cacheRead + output * p.output) / 1_000_000.0 +
                webSearches * Config.PRICE_WEB_SEARCH
        }

        /** Dolar cinsinden yaklaşık maliyet. */
        fun cost(): Double = usd

        val tokens get() = input + cacheWrite + cacheRead + output

        fun toJson(): JSONObject = JSONObject().put("in", input).put("cw", cacheWrite).put("cr", cacheRead)
            .put("out", output).put("web", webSearches).put("req", requests).put("usd", usd)

        companion object {
            /** Eski kayıtlarda "usd" yoktur: hızlı modelin fiyatıyla hesaplanır (o zamanlar tek model vardı). */
            fun from(o: JSONObject, model: String = Config.MODEL_FAST): Delta {
                val d = Delta(
                    o.optLong("in"), o.optLong("cw"), o.optLong("cr"), o.optLong("out"), o.optLong("web"), o.optLong("req"),
                    model
                )
                d.usd = if (o.has("usd")) o.optDouble("usd") else d.priced()
                return d
            }

            /** API cevabındaki "usage" nesnesinden. Maliyet [Usage.record] sırasında hesaplanır. */
            fun fromApi(u: JSONObject?, model: String = Config.MODEL_FAST): Delta = if (u == null) Delta(model = model) else Delta(
                u.optLong("input_tokens"), u.optLong("cache_creation_input_tokens"), u.optLong("cache_read_input_tokens"),
                u.optLong("output_tokens"),
                u.optJSONObject("server_tool_use")?.optLong("web_search_requests") ?: 0, 1, model
            )
        }
    }

    /**
     * Bir kayıt satırının (görüşme, rüya, tek seferlik iş) toplamı ve model başına dökümü.
     * Döküm "models" alanına yazılır; eski kayıtlarda yoksa tamamı hızlı model sayılır.
     */
    class Bucket {
        val total = Delta()
        val byModel = LinkedHashMap<String, Delta>()

        fun add(d: Delta) {
            d.usd = d.priced()
            total.add(d)
            byModel.getOrPut(d.model) { Delta(model = d.model) }.add(d)
        }

        fun reset() { total.input = 0; total.cacheWrite = 0; total.cacheRead = 0; total.output = 0
            total.webSearches = 0; total.requests = 0; total.usd = 0.0; byModel.clear() }

        fun toJson(): JSONObject {
            val o = total.toJson()
            val m = JSONObject()
            byModel.forEach { (k, v) -> m.put(k, v.toJson()) }
            return o.put("models", m)
        }

        /** Kayıttan geri yükle (eski kayıt: tek parça, hızlı model). */
        fun addEntry(e: JSONObject) {
            val ms = e.optJSONObject("models")
            if (ms == null) {
                val d = Delta.from(e)
                total.add(d)
                byModel.getOrPut(d.model) { Delta(model = d.model) }.add(d)
                return
            }
            ms.keys().forEach { k ->
                val d = Delta.from(ms.getJSONObject(k), k)
                total.add(d)
                byModel.getOrPut(k) { Delta(model = k) }.add(d)
            }
        }
    }

    /** Bir kaydın model başına dökümü (eski kayıt: tek satır, hızlı model). */
    fun modelsOf(entry: JSONObject): Map<String, Delta> = Bucket().also { it.addEntry(entry) }.byModel

    /** Süzgeçten geçen kayıtlarda model başına toplam. */
    fun totalByModel(filter: (Long) -> Boolean): Map<String, Delta> {
        val b = Bucket()
        sessions().filter { filter(it.optLong("t")) }.forEach { b.addEntry(it) }
        return b.byModel
    }

    private const val MAX_SESSIONS = 200
    private lateinit var prefs: SharedPreferences
    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val current = Bucket()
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
    private val extra = ThreadLocal<Bucket?>()

    /** [block] içinde bu iş parçacığından giden Claude istekleri görüşmeye değil, [label] adlı ayrı satıra yazılır. */
    fun <T> separate(label: String, block: () -> T): T {
        if (extra.get() != null) return block() // iç içe çağrı: dıştaki satıra eklenir
        val d = Bucket()
        extra.set(d)
        val start = System.currentTimeMillis()
        try {
            return block()
        } finally {
            extra.set(null)
            synchronized(this) {
                if (::prefs.isInitialized && d.total.requests > 0) {
                    val entry = d.toJson().put("t", start).put("end", System.currentTimeMillis())
                        .put("label", label.take(60)).put("extra", true)
                    save((sessions() + entry).takeLast(MAX_SESSIONS))
                    AppLog.log("$label kullanımı: ${d.total.tokens} token, ~${cents(d.total.cost())}")
                }
            }
        }
    }

    // ---- Gece "rüya" turu: ayrı satır ----
    private val dream = Bucket()
    @Volatile private var dreamThread: Thread? = null

    /** Çağıran iş parçacığının ClaudeClient isteklerini "rüya" kaydına yazar. */
    @Synchronized
    fun beginDream() {
        dream.reset()
        dreamThread = Thread.currentThread()
    }

    @Synchronized
    fun endDream() {
        dreamThread = null
        if (!::prefs.isInitialized || dream.total.requests == 0L) return
        val now = System.currentTimeMillis()
        val entry = dream.toJson().put("t", now).put("end", now).put("label", "🌙 Rüya (gece hafıza turu)").put("dream", true)
        save((sessions() + entry).takeLast(MAX_SESSIONS))
        AppLog.log("Rüya kullanımı: ${dream.total.tokens} token, ~${cents(dream.total.cost())}")
    }

    @Synchronized
    fun beginSession() {
        sessionStart = System.currentTimeMillis()
        current.reset()
    }

    @Synchronized
    fun endSession(label: String) {
        if (sessionStart == 0L || !::prefs.isInitialized) return
        val entry = current.toJson().put("t", sessionStart).put("end", System.currentTimeMillis())
            .put("label", label.take(60))
        sessionStart = 0L
        if (current.total.requests == 0L) return
        save((sessions() + entry).takeLast(MAX_SESSIONS))
        AppLog.log("Görüşme kullanımı: ${current.total.tokens} token, ~${cents(current.total.cost())}")
    }

    private fun addToLast(d: Delta) {
        if (!::prefs.isInitialized) return
        val list = sessions().toMutableList()
        val idx = list.indexOfLast { !it.optBoolean("dream") && !it.optBoolean("extra") }
        if (idx < 0) return
        val last = list[idx]
        val merged = Bucket().apply { addEntry(last); add(d) }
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
        val b = Bucket()
        sessions().filter { filter(it.optLong("t")) }.forEach { b.addEntry(it) }
        return b.total
    }

    /** Bugünkü internet araması sayısı (biten görüşmeler + açık görüşme). */
    @Synchronized
    fun webSearchesToday(): Long {
        val past = if (::prefs.isInitialized) total { isToday(it) }.webSearches else 0L
        return past + (if (sessionStart != 0L) current.total.webSearches else 0L)
    }

    /** Olay kapısı: bugün küçük modele sorulan olay sayısı (maliyet sınırı için; gün değişince sıfırlanır). */
    @Synchronized
    fun eventTriagesToday(): Int {
        if (!::prefs.isInitialized) return 0
        return if (prefs.getString("event_triage_day", "") == dayFmt.format(Date())) prefs.getInt("event_triage_count", 0) else 0
    }

    @Synchronized
    fun recordEventTriage() {
        if (!::prefs.isInitialized) return
        val n = eventTriagesToday() + 1
        prefs.edit().putString("event_triage_day", dayFmt.format(Date())).putInt("event_triage_count", n).apply()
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
