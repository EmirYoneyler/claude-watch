package com.emir.watchbttest.widgets

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Sesle kurulan pano tarifi: başlık + satırlar; her satır bir araca (kaynağa) bağlı.
 * Android'e bağlı değil: sadece bir dosya alır (filesDir/panel.json), bu yüzden birim testle denenebilir.
 */
class PanelStore(private val file: File) {

    enum class Source(val key: String, val help: String) {
        CALENDAR_NEXT("calendar_next", "takvimdeki sıradaki etkinlik (arg boş)"),
        WEATHER("weather", "anlık hava (arg: yer, boşsa İstanbul)"),
        STUDY_DUE("study_due", "sıradaki çalışma konusu (arg: ders adı, boşsa tüm dersler)"),
        JOB_STATUS("job_status", "devredilen işin durumu (arg: işin adından bir parça, boşsa en son iş)"),
        COUNTDOWN("countdown", "geri sayım (arg: yyyy-MM-dd tarih)"),
        SPEND("spend", "harcama kutusu: bildirimlere göre toplam harcama (arg: bugun, hafta, ay ya da gecen_ay; boşsa ay)");

        companion object {
            fun of(key: String): Source? = values().firstOrNull { it.key == key.trim().lowercase() }
        }
    }

    data class Row(val label: String, val source: Source, val arg: String)
    data class Spec(val title: String, val rows: List<Row>)

    private val lock = Any()

    fun get(): Spec = synchronized(lock) { load() }

    /** Panoyu baştan kurar. Geçersiz satırlar atılır; atılanların sayısını da döndürür. */
    fun set(title: String, rows: List<Row>): Pair<Spec, Int> = synchronized(lock) {
        val ok = rows.filter { it.label.isNotBlank() }.map { clean(it) }.take(MAX_ROWS)
        val spec = Spec(title.trim().take(MAX_TITLE).ifBlank { "Jarvis" }, ok)
        save(spec)
        spec to (rows.size - ok.size)
    }

    /** Satır ekler; pano doluysa false. Aynı etiketli satır varsa onu günceller. */
    fun addRow(row: Row): Boolean = synchronized(lock) {
        val cur = load()
        val r = clean(row)
        val i = cur.rows.indexOfFirst { it.label.equals(r.label, ignoreCase = true) }
        val rows = when {
            i >= 0 -> cur.rows.toMutableList().also { it[i] = r }
            cur.rows.size >= MAX_ROWS -> return@synchronized false
            else -> cur.rows + r
        }
        save(cur.copy(rows = rows))
        true
    }

    fun clear() = synchronized(lock) { save(Spec("Jarvis", emptyList())) }

    /** Geri alma için: panoyu verilen eski tarife aynen döndürür. */
    fun restore(spec: Spec) = synchronized(lock) { save(spec) }

    private fun clean(r: Row) = Row(r.label.trim().take(MAX_LABEL), r.source, r.arg.trim().take(MAX_ARG))

    private fun load(): Spec = try {
        if (!file.exists()) Spec("Jarvis", emptyList()) else fromJson(JSONObject(file.readText()))
    } catch (e: Exception) {
        Spec("Jarvis", emptyList())
    }

    private fun save(spec: Spec) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(toJson(spec).toString())
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }

    companion object {
        const val MAX_ROWS = 6
        private const val MAX_TITLE = 40
        private const val MAX_LABEL = 30
        private const val MAX_ARG = 60

        /** {title, rows:[{label, source, arg}]} */
        fun toJson(spec: Spec): JSONObject = JSONObject()
            .put("title", spec.title)
            .put("rows", JSONArray().also { a ->
                spec.rows.forEach { a.put(JSONObject().put("label", it.label).put("source", it.source.key).put("arg", it.arg)) }
            })

        fun fromJson(o: JSONObject): Spec {
            val arr = o.optJSONArray("rows") ?: JSONArray()
            val rows = (0 until arr.length()).mapNotNull { i ->
                val r = arr.optJSONObject(i) ?: return@mapNotNull null
                val src = Source.of(r.optString("source")) ?: return@mapNotNull null
                Row(r.optString("label"), src, r.optString("arg"))
            }
            return Spec(o.optString("title").ifBlank { "Jarvis" }, rows)
        }
    }
}
