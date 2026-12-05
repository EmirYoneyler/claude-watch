package com.emir.watchbttest.learning

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Yanlış anladım defteri: filesDir/misunderstandings.json. Jarvis'in yanlış anladığı anların kısa kaydı.
 * İlk sürümde iki tetikleyici var: "geri al" kullanımı ([UNDO]) ve açık komut ("bunu yanlış anladın", [EXPLICIT]).
 * "Hayır/yanlış ile başlayan düzeltme" ve "2 dakikada aynı isteğin tekrarı" bilerek yok: "hayır" her zaman düzeltme değildir.
 *
 * Gizlilik: yalnızca Emir'in kısa isteği, çağrılan aracın adı ve düzeltme cümlesi tutulur (her biri kısaltılır);
 * kayıtlar 7 gün sonra silinir. Dosya yedeklemeden hariçtir. Android'e bağlı değil (dosya alır): birim testle denenir.
 */
class MisunderstandingLog(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {

    data class Entry(
        val id: Long,
        val time: Long,
        /** [UNDO] ya da [EXPLICIT]. */
        val trigger: String,
        /** Emir'in asıl isteği (kısa). */
        val request: String,
        /** Jarvis'in çağırdığı araç ("" = bilinmiyor). */
        val tool: String,
        /** Düzeltme metni ya da geri alınan işlemin özeti. */
        val correction: String,
        /** Gece turu bu kaydı işledi. */
        val learned: Boolean = false,
    ) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("t", time).put("trg", trigger).put("req", request)
            .put("tool", tool).put("cor", correction).put("lr", learned)
    }

    private val lock = Any()

    /** Kayıt ekler. İstek ve düzeltme ikisi de boşsa ya da aynı olay 2 dakika içinde zaten yazıldıysa null. */
    fun add(trigger: String, request: String, tool: String, correction: String): Entry? = synchronized(lock) {
        val req = clean(request, 160)
        val cor = clean(correction, 200)
        if (req.isEmpty() && cor.isEmpty()) return null
        val now = clock()
        val list = load().filter { now - it.time <= KEEP_MS }.toMutableList()
        if (list.any { it.trigger == trigger && it.request == req && it.correction == cor && now - it.time < DUP_MS }) return null
        val e = Entry((list.maxOfOrNull { it.id } ?: 0L) + 1, now, trigger, req, clean(tool, 60), cor)
        list += e
        while (list.size > MAX_ENTRIES) list.removeAt(0)
        save(list)
        e
    }

    /** Eskiden yeniye bütün geçerli kayıtlar. */
    fun all(): List<Entry> = synchronized(lock) { load().filter { clock() - it.time <= KEEP_MS } }

    /** Gece turunun işleyeceği kayıtlar: son [windowMs] içinde, henüz işlenmemiş. */
    fun unlearned(windowMs: Long = DAY_MS): List<Entry> = all().filter { !it.learned && clock() - it.time <= windowMs }

    /** Son [windowMs] içindeki kayıt sayısı (işlenmiş olsun olmasın; sabah brifingi için). */
    fun countRecent(windowMs: Long = 36 * 3_600_000L): Int = all().count { clock() - it.time <= windowMs }

    fun markLearned(ids: Collection<Long>) = synchronized(lock) {
        if (ids.isEmpty()) return@synchronized
        save(load().map { if (it.id in ids) it.copy(learned = true) else it })
    }

    fun delete(id: Long): Boolean = synchronized(lock) {
        val list = load()
        val keep = list.filter { it.id != id }
        if (keep.size != list.size) save(keep)
        keep.size != list.size
    }

    fun clear() = synchronized(lock) { save(emptyList()) }

    private fun load(): List<Entry> = try {
        if (!file.exists()) emptyList() else {
            val a = JSONArray(file.readText())
            List(a.length()) { a.getJSONObject(it) }.map {
                Entry(it.optLong("id"), it.optLong("t"), it.optString("trg"), it.optString("req"), it.optString("tool"),
                    it.optString("cor"), it.optBoolean("lr"))
            }
        }
    } catch (e: Exception) { emptyList() }

    private fun save(list: List<Entry>) {
        val a = JSONArray(); list.forEach { a.put(it.toJson()) }
        file.parentFile?.mkdirs()
        file.writeText(a.toString())
    }

    private fun clean(s: String, max: Int) = s.replace(Regex("\\s+"), " ").trim().take(max)

    companion object {
        const val UNDO = "geri_al"
        const val EXPLICIT = "acik_komut"
        const val KEEP_MS = 7 * 86_400_000L
        const val DAY_MS = 24 * 3_600_000L
        const val DUP_MS = 2 * 60_000L
        const val MAX_ENTRIES = 100

        @Volatile private var shared: MisunderstandingLog? = null

        fun get(context: Context): MisunderstandingLog =
            shared ?: synchronized(this) {
                shared ?: MisunderstandingLog(File(context.applicationContext.filesDir, "misunderstandings.json")).also { shared = it }
            }

        fun triggerLabel(t: String) = when (t) { UNDO -> "Geri al"; EXPLICIT -> "\"Yanlış anladın\" dedin"; else -> t }
    }
}
