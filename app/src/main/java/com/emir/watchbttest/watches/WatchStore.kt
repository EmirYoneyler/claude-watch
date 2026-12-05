package com.emir.watchbttest.watches

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Nöbetlerin kaydı: filesDir/watches.json. Her nöbet: Emir'in koşulu (tek cümlelik ölçüt), kontrol yöntemi
 * (web: telefonun herkese açık sayfayı okuması; el: Jarvis'in yazdığı bir el), aralık, son görülen özet, son kontrol,
 * bitiş tarihi ve sayaçlar. Sayfa içeriği saklanmaz; yalnızca modelin yazdığı kısa özet ve içeriğin parmak izi (hash).
 * Android'e bağlı değil (dosya alır), birim testle denenir. Saklama düzeni PrepStore/CommitmentStore'a benzer.
 */
class WatchStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {

    data class Watch(
        val id: Long,
        /** Emir'in kendi sözleriyle isteği (sayfada gösterilir). */
        val question: String,
        /** Kontrol edilebilir tek cümlelik ölçüt; model bunu değerlendirir. */
        val criterion: String,
        /** [WEB] ya da [HAND]. */
        val method: String,
        /** web: sayfa adresi; el: elin adı. */
        val target: String,
        val intervalMin: Int,
        val created: Long,
        val expires: Long,
        /** true: koşul sağlanınca bildirim + arama. */
        val important: Boolean,
        /** Modelin son yazdığı durum özeti (son görülen değer). */
        val lastValue: String = "",
        /** Son başarılı değerlendirilen içeriğin parmak izi; aynıysa model çağrılmaz. */
        val lastHash: String = "",
        val lastMet: Boolean = false,
        val lastCheck: Long = 0,
        /** [OK], [ERROR], [LIMIT] ya da "" (henüz bakılmadı). */
        val lastStatus: String = "",
        val lastError: String = "",
        val failStreak: Int = 0,
        /** Bu hata serisi için "kontrol edemedim" bildirimi gitti mi (tekrar etmesin). */
        val failNotified: Boolean = false,
        val checks: Int = 0,
        val triggers: Int = 0,
        val lastTrigger: Long = 0,
        /** Günlük sayaçlar: [day] "yyyy-MM-dd" (İstanbul). */
        val day: String = "",
        val checksToday: Int = 0,
        val tokensToday: Long = 0,
    )

    private val lock = Any()
    private var cache: MutableList<Watch>? = null

    private fun items(): MutableList<Watch> = cache ?: load().also { cache = it }

    fun all(): List<Watch> = synchronized(lock) { items().toList() }

    fun get(id: Long): Watch? = synchronized(lock) { items().firstOrNull { it.id == id } }

    fun active(now: Long = clock()): List<Watch> = all().filter { !WatchLogic.isExpired(it, now) }

    /** Yeni nöbet ekler; sınır ya da boş alan sorunu varsa null ve neden için [WatchLogic.validate] kullanılır. */
    fun add(question: String, criterion: String, method: String, target: String, intervalMin: Int, days: Int, important: Boolean): Watch =
        synchronized(lock) {
            val list = items()
            val now = clock()
            val w = Watch(
                (list.maxOfOrNull { it.id } ?: 0L) + 1, question.trim().take(200), criterion.trim().take(240), method, target.trim().take(300),
                WatchLogic.clampInterval(intervalMin), now, now + WatchLogic.clampDays(days) * DAY_MS, important
            )
            list += w
            save(list)
            w
        }

    /** Silinmiş bir nöbeti kimliğiyle geri koyar (geri al). Kimlik doluysa false. */
    fun restore(w: Watch): Boolean = synchronized(lock) {
        val list = items()
        if (list.any { it.id == w.id }) return false
        list += w
        list.sortBy { it.id }
        save(list)
        true
    }

    fun update(id: Long, change: (Watch) -> Watch): Watch? = synchronized(lock) {
        val list = items()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return null
        list[i] = change(list[i])
        save(list)
        list[i]
    }

    fun remove(id: Long): Watch? = synchronized(lock) {
        val list = items()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return null
        val w = list.removeAt(i)
        save(list)
        w
    }

    fun clear() = synchronized(lock) { items().clear(); save(items()) }

    /** Bitiş tarihi üzerinden [PRUNE_AFTER_DAYS] gün geçmiş nöbetleri atar. */
    fun prune(now: Long = clock()): Int = synchronized(lock) {
        val list = items()
        val before = list.size
        list.removeAll { it.expires + PRUNE_AFTER_DAYS * DAY_MS < now }
        if (list.size != before) save(list)
        before - list.size
    }

    private fun load(): MutableList<Watch> = try {
        if (!file.exists()) mutableListOf() else {
            val a = JSONObject(file.readText()).optJSONArray("watches") ?: JSONArray()
            MutableList(a.length()) { fromJson(a.getJSONObject(it)) }
        }
    } catch (e: Exception) { mutableListOf() }

    private fun save(list: List<Watch>) {
        try {
            val a = JSONArray()
            list.forEach { a.put(toJson(it)) }
            val tmp = File(file.path + ".tmp")
            tmp.writeText(JSONObject().put("watches", a).toString())
            if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        } catch (e: Exception) { /* kayıt başarısızsa asıl işi bozma */ }
    }

    companion object {
        const val WEB = "web"
        const val HAND = "el"
        const val OK = "ok"
        const val ERROR = "hata"
        const val LIMIT = "sinir"
        const val DAY_MS = 24L * 60 * 60 * 1000
        private const val PRUNE_AFTER_DAYS = 14

        fun toJson(w: Watch): JSONObject = JSONObject().put("id", w.id).put("q", w.question).put("c", w.criterion)
            .put("m", w.method).put("t", w.target).put("iv", w.intervalMin).put("cr", w.created).put("ex", w.expires)
            .put("imp", w.important).put("lv", w.lastValue).put("lh", w.lastHash).put("met", w.lastMet).put("lc", w.lastCheck)
            .put("st", w.lastStatus).put("err", w.lastError).put("fs", w.failStreak).put("fn", w.failNotified)
            .put("n", w.checks).put("tr", w.triggers).put("lt", w.lastTrigger)
            .put("d", w.day).put("cd", w.checksToday).put("td", w.tokensToday)

        fun fromJson(o: JSONObject) = Watch(
            o.optLong("id"), o.optString("q"), o.optString("c"), o.optString("m", WEB), o.optString("t"),
            o.optInt("iv", WatchLogic.DEFAULT_INTERVAL_MIN), o.optLong("cr"), o.optLong("ex"), o.optBoolean("imp"),
            o.optString("lv"), o.optString("lh"), o.optBoolean("met"), o.optLong("lc"), o.optString("st"), o.optString("err"),
            o.optInt("fs"), o.optBoolean("fn"), o.optInt("n"), o.optInt("tr"), o.optLong("lt"),
            o.optString("d"), o.optInt("cd"), o.optLong("td"),
        )

        @Volatile private var inst: WatchStore? = null

        fun get(context: Context): WatchStore =
            inst ?: synchronized(this) { inst ?: WatchStore(File(context.applicationContext.filesDir, "watches.json")).also { inst = it } }
    }
}
