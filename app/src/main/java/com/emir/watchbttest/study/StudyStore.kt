package com.emir.watchbttest.study

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Ders → kavram → {puan, son_soru, sonraki_tarih} deposu (filesDir/study.json).
 * Android'e bağlı değil: sadece bir dosya alır, bu yüzden birim testle denenebilir.
 *
 * Aralık kuralı (SM-2 tarzı, sadeleştirilmiş): doğruysa aralık 2.5 kat, kısmen doğruysa aynı kalır,
 * yanlışsa 10 dakikaya iner.
 */
class StudyStore(private val file: File, private val clock: () -> Long = { System.currentTimeMillis() }) {

    enum class Verdict { CORRECT, PARTIAL, WRONG }

    data class Concept(
        val name: String,
        val score: Int,            // 0..100, ne kadar biliyor
        val lastQuestion: String,
        val nextDue: Long,         // epoch ms
        val intervalMin: Double    // dakika
    )

    private val lock = Any()

    private fun load(): JSONObject = try {
        if (file.exists()) JSONObject(file.readText()) else JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    private fun save(root: JSONObject) {
        // Yarım yazılmış dosya kalmasın: önce geçici dosyaya yaz, sonra yerine taşı
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(file)) { file.writeText(root.toString()); tmp.delete() }
    }

    private fun course(root: JSONObject, name: String): JSONObject? {
        val key = root.keys().asSequence().firstOrNull { it.equals(name.trim(), ignoreCase = true) }
        return key?.let { root.getJSONObject(it) }
    }

    /** Dersi (varsa üzerine yazmadan birleştirerek) kavramlarıyla ekler. Eklenen yeni kavram sayısını döndürür. */
    fun addCourse(name: String, notes: String, concepts: List<String>): Int = synchronized(lock) {
        val root = load()
        val existingKey = root.keys().asSequence().firstOrNull { it.equals(name.trim(), ignoreCase = true) }
        val c = existingKey?.let { root.getJSONObject(it) } ?: JSONObject().put("notes", "").put("concepts", JSONObject())
        val old = c.optString("notes")
        c.put("notes", (if (old.isBlank()) notes else "$old\n$notes").takeLast(MAX_NOTES))
        val map = c.getJSONObject("concepts")
        var added = 0
        for (raw in concepts) {
            val k = raw.trim().take(80)
            if (k.isEmpty() || map.has(k)) continue
            map.put(k, JSONObject().put("score", 0).put("last_question", "").put("next_due", 0L).put("interval_min", 0.0))
            added++
        }
        root.put(existingKey ?: name.trim(), c)
        save(root)
        added
    }

    fun courses(): List<String> = synchronized(lock) { load().keys().asSequence().toList() }

    fun notes(course: String): String = synchronized(lock) { course(load(), course)?.optString("notes").orEmpty() }

    fun concepts(course: String): List<Concept> = synchronized(lock) {
        val c = course(load(), course) ?: return emptyList()
        val m = c.getJSONObject("concepts")
        m.keys().asSequence().map { k -> toConcept(k, m.getJSONObject(k)) }.toList()
    }

    private fun toConcept(k: String, o: JSONObject) = Concept(
        k, o.optInt("score"), o.optString("last_question"), o.optLong("next_due"), o.optDouble("interval_min")
    )

    /** Sorulacak kavram: vakti gelmişlerden en düşük puanlı; hiçbiri gelmediyse null. [course] boşsa tüm dersler. */
    fun nextToAsk(course: String? = null): Pair<String, Concept>? = synchronized(lock) {
        val now = clock()
        val names = if (course.isNullOrBlank()) courses() else listOfNotNull(courses().firstOrNull { it.equals(course.trim(), true) })
        names.flatMap { n -> concepts(n).map { n to it } }
            .filter { it.second.nextDue <= now }
            .minWithOrNull(compareBy({ it.second.score }, { it.second.nextDue }))
    }

    /** En zayıf kavramlar (puana göre artan). Hiç sorulmamış olanlar da puan 0 ile gelir. */
    fun weakest(course: String? = null, limit: Int = 5): List<Pair<String, Concept>> = synchronized(lock) {
        val names = if (course.isNullOrBlank()) courses() else listOfNotNull(courses().firstOrNull { it.equals(course.trim(), true) })
        names.flatMap { n -> concepts(n).map { n to it } }.sortedBy { it.second.score }.take(limit)
    }

    /** Sorulan soruyu kaydeder (cevap beklerken kavram tekrar seçilmesin diye vakti ileri atılmaz, sadece soru yazılır). */
    fun setQuestion(course: String, concept: String, question: String): Boolean = synchronized(lock) {
        val root = load()
        val o = course(root, course)?.getJSONObject("concepts")?.optJSONObject(concept) ?: return false
        o.put("last_question", question.take(400))
        save(root)
        true
    }

    /** Değerlendirmeyi uygular: puanı ve sonraki tarihi günceller. Yeni kavram durumunu döndürür. */
    fun applyVerdict(course: String, concept: String, v: Verdict): Concept? = synchronized(lock) {
        val root = load()
        val o = course(root, course)?.getJSONObject("concepts")?.optJSONObject(concept) ?: return null
        val score = o.optInt("score")
        val prev = o.optDouble("interval_min")
        val newScore: Int
        val interval: Double
        when (v) {
            Verdict.CORRECT -> { newScore = (score + 25).coerceAtMost(100); interval = if (prev < FIRST_INTERVAL_MIN) FIRST_INTERVAL_MIN else prev * 2.5 }
            Verdict.PARTIAL -> { newScore = (score + 10).coerceAtMost(100); interval = if (prev < FIRST_INTERVAL_MIN) FIRST_INTERVAL_MIN else prev }
            Verdict.WRONG -> { newScore = (score - 20).coerceAtLeast(0); interval = WRONG_INTERVAL_MIN }
        }
        o.put("score", newScore).put("interval_min", interval).put("next_due", clock() + (interval * 60_000).toLong())
        save(root)
        toConcept(concept, o)
    }

    companion object {
        const val WRONG_INTERVAL_MIN = 10.0
        const val FIRST_INTERVAL_MIN = 24 * 60.0 // ilk doğrudan sonra 1 gün; sonra x2.5
        private const val MAX_NOTES = 20_000
    }
}
