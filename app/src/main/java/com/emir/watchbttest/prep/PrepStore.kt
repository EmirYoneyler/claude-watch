package com.emir.watchbttest.prep

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Hazırlık turunun kaydı: filesDir/prep_runs.json. Her tur için yalnızca sayılar ve (uyarı varsa) Claude'un tek cümlesi;
 * ileti içeriği asla saklanmaz. Emir'in "tamam, hallettim" / "boşa uyarıydı" cevapları eşik ayarı için sayılır.
 * Android'e bağlı değil (dosya alır), birim testle denenir.
 */
class PrepStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {

    /** [answer]: "" (uyarı yok), [PENDING], [HANDLED] ya da [WASTED]. */
    data class Run(
        val id: Long, val t: Long, val events: Int, val checked: Int,
        val notified: Boolean, val sentence: String, val confidence: Int, val answer: String,
    )

    private val lock = Any()
    private var cache: MutableList<Run>? = null
    private var on: Boolean? = null

    private fun items(): MutableList<Run> = cache ?: load().also { cache = it }

    fun enabled(): Boolean = synchronized(lock) { items(); on ?: true }

    fun setEnabled(v: Boolean) = synchronized(lock) { items(); on = v; save(items()) }

    fun record(events: Int, checked: Int, notified: Boolean, sentence: String, confidence: Int): Run = synchronized(lock) {
        val list = items()
        val now = clock()
        val r = Run((list.maxOfOrNull { it.id } ?: 0L) + 1, now, events, checked, notified, sentence.take(240), confidence,
            if (notified) PENDING else "")
        list += r
        while (list.size > MAX_RUNS) list.removeAt(0)
        save(list)
        r
    }

    fun runs(): List<Run> = synchronized(lock) { items().toList().reversed() }

    fun lastRun(): Run? = synchronized(lock) { items().lastOrNull() }

    /** Cevap bekleyen son uyarı. */
    fun pending(): Run? = synchronized(lock) { items().lastOrNull { it.answer == PENDING } }

    /** @return cevabı kaydedilen tur; kayıt ya da bekleyen uyarı yoksa null. */
    fun answer(id: Long, answer: String): Run? = synchronized(lock) {
        if (answer != HANDLED && answer != WASTED) return null
        val list = items()
        val i = list.indexOfFirst { it.id == id && it.notified }
        if (i < 0) return null
        list[i] = list[i].copy(answer = answer)
        save(list)
        list[i]
    }

    /** Son [last] uyarı içinde (işe yaradı, boşa) sayısı. Cevapsızlar sayılmaz. */
    fun feedback(last: Int = 20): Pair<Int, Int> = synchronized(lock) {
        val answered = items().filter { it.answer == HANDLED || it.answer == WASTED }.takeLast(last)
        answered.count { it.answer == HANDLED } to answered.count { it.answer == WASTED }
    }

    /** Şu anki uyarı eşiği (geri bildirime göre). */
    fun threshold(): Int = feedback().let { (h, w) -> PrepLogic.threshold(h, w) }

    fun notifiedCount(): Int = synchronized(lock) { items().count { it.notified } }

    fun clear() = synchronized(lock) { items().clear(); save(items()) }

    private fun load(): MutableList<Run> = try {
        if (!file.exists()) mutableListOf() else {
            val o = JSONObject(file.readText())
            if (o.has("on")) on = o.optBoolean("on", true)
            val a = o.optJSONArray("runs") ?: JSONArray()
            MutableList(a.length()) { i ->
                val r = a.getJSONObject(i)
                Run(r.optLong("id"), r.optLong("t"), r.optInt("events"), r.optInt("checked"), r.optBoolean("notified"),
                    r.optString("sentence"), r.optInt("confidence"), r.optString("answer"))
            }
        }
    } catch (e: Exception) { mutableListOf() }

    private fun save(list: List<Run>) {
        try {
            val a = JSONArray()
            list.forEach {
                a.put(JSONObject().put("id", it.id).put("t", it.t).put("events", it.events).put("checked", it.checked)
                    .put("notified", it.notified).put("sentence", it.sentence).put("confidence", it.confidence).put("answer", it.answer))
            }
            val o = JSONObject().put("runs", a)
            on?.let { o.put("on", it) }
            file.writeText(o.toString())
        } catch (e: Exception) { /* kayıt başarısızsa asıl işi bozma */ }
    }

    companion object {
        const val PENDING = "bekliyor"
        const val HANDLED = "hallettim"
        const val WASTED = "bosa"
        private const val MAX_RUNS = 60

        @Volatile private var inst: PrepStore? = null

        fun get(context: Context): PrepStore =
            inst ?: synchronized(this) { inst ?: PrepStore(File(context.applicationContext.filesDir, "prep_runs.json")).also { inst = it } }
    }
}
