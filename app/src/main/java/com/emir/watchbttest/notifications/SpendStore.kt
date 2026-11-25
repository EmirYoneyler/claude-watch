package com.emir.watchbttest.notifications

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Harcama defteri: filesDir/spend.json. Yalnızca tutar, işyeri, kategori, banka adı ve zaman saklanır;
 * ham bildirim metni hiçbir yere yazılmaz. Dosya yedeklemeden hariçtir (res/xml/backup_rules.xml,
 * data_extraction_rules.xml). Android'e bağlı değil (dosya alır), bu yüzden birim testle denenir.
 */
class SpendStore(private val file: File) {

    class Entry(val kurus: Long, val merchant: String, val category: String, val time: Long, val bank: String)

    private val lock = Any()
    private var cache: MutableList<Entry>? = null

    private fun items(): MutableList<Entry> = cache ?: load().also { cache = it }

    /** @return false: aynı harcama zaten kayıtlı (banka uygulaması bildirimi güncelleyip tekrar atabilir). */
    fun add(s: SpendParser.Spend): Boolean = synchronized(lock) {
        val list = items()
        if (list.any { it.kurus == s.kurus && it.merchant == s.merchant && Math.abs(it.time - s.time) < DEDUPE_MS }) return false
        list += Entry(s.kurus, s.merchant, s.category, s.time, s.bank)
        val cutoff = s.time - RETENTION_MS
        list.removeAll { it.time < cutoff }
        while (list.size > MAX_ITEMS) list.removeAt(0)
        save(list)
        true
    }

    /** En yeniden en eskiye. */
    fun all(): List<Entry> = synchronized(lock) { items().sortedByDescending { it.time } }

    fun remove(e: Entry) = synchronized(lock) {
        val list = items()
        list.remove(e)
        save(list)
    }

    fun clear() = synchronized(lock) {
        items().clear()
        file.delete()
    }

    private fun load(): MutableList<Entry> = try {
        if (!file.exists()) mutableListOf() else {
            val arr = JSONArray(file.readText())
            MutableList(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                Entry(o.optLong("k"), o.optString("m"), o.optString("c"), o.optLong("t"), o.optString("b"))
            }
        }
    } catch (e: Exception) {
        mutableListOf()
    }

    private fun save(list: List<Entry>) {
        try {
            file.parentFile?.mkdirs()
            val arr = JSONArray()
            list.forEach { arr.put(JSONObject().put("k", it.kurus).put("m", it.merchant).put("c", it.category).put("t", it.time).put("b", it.bank)) }
            val tmp = File(file.path + ".tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        } catch (e: Exception) {
            // Kayıt başarısızsa bellekteki liste yine de çalışır
        }
    }

    companion object {
        const val DEDUPE_MS = 120_000L
        const val RETENTION_MS = 400L * 24 * 60 * 60 * 1000
        private const val MAX_ITEMS = 3000

        @Volatile private var shared: SpendStore? = null
        fun get(context: Context): SpendStore =
            shared ?: synchronized(this) {
                shared ?: SpendStore(File(context.applicationContext.filesDir, "spend.json")).also { shared = it }
            }
    }
}

/** Dönem toplamları ve tekrar eden çekimler. Saf fonksiyonlar: zaman ve saat dilimi dışarıdan verilir. */
object SpendReport {

    enum class Period(val key: String, val label: String) {
        TODAY("bugun", "bugün"), WEEK("hafta", "bu hafta"), MONTH("ay", "bu ay"), LAST_MONTH("gecen_ay", "geçen ay");

        companion object {
            fun of(key: String?): Period? = values().firstOrNull { it.key == key?.trim()?.lowercase(Locale.ROOT) }
        }
    }

    val ISTANBUL: TimeZone = TimeZone.getTimeZone("Europe/Istanbul")

    /** [başlangıç, bitiş) milisaniye. Hafta pazartesi başlar. */
    fun range(p: Period, now: Long, tz: TimeZone = ISTANBUL): Pair<Long, Long> {
        val c = Calendar.getInstance(tz).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        return when (p) {
            Period.TODAY -> c.timeInMillis to now + 1
            Period.WEEK -> {
                c.add(Calendar.DAY_OF_YEAR, -((c.get(Calendar.DAY_OF_WEEK) + 5) % 7)) // pazartesi
                c.timeInMillis to now + 1
            }
            Period.MONTH -> { c.set(Calendar.DAY_OF_MONTH, 1); c.timeInMillis to now + 1 }
            Period.LAST_MONTH -> {
                c.set(Calendar.DAY_OF_MONTH, 1)
                val end = c.timeInMillis
                c.add(Calendar.MONTH, -1)
                c.timeInMillis to end
            }
        }
    }

    class Summary(val totalKurus: Long, val count: Int, val byCategory: List<Pair<String, Long>>)

    fun summarize(items: List<SpendStore.Entry>, from: Long, to: Long, category: String? = null, merchant: String? = null): Summary {
        val sel = items.filter {
            it.time in from until to &&
                (category.isNullOrBlank() || it.category.equals(category.trim(), ignoreCase = true)) &&
                (merchant.isNullOrBlank() || SpendParser.norm(it.merchant).contains(SpendParser.norm(merchant.trim())))
        }
        val by = sel.groupBy { it.category }.map { it.key to it.value.sumOf { e -> e.kurus } }.sortedByDescending { it.second }
        return Summary(sel.sumOf { it.kurus }, sel.size, by)
    }

    class Subscription(val merchant: String, val kurus: Long, val months: Int)

    /**
     * Aynı işyerinden en az 2 farklı ayda, birbirine yakın (±%15) tutarlı çekim = abonelik.
     * Tutar: son çekimin tutarı.
     */
    fun subscriptions(items: List<SpendStore.Entry>, tz: TimeZone = ISTANBUL): List<Subscription> {
        fun monthOf(t: Long) = Calendar.getInstance(tz).apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 12 + it.get(Calendar.MONTH) }
        return items.filter { it.merchant != "bilinmeyen işyeri" }
            .groupBy { SpendParser.norm(it.merchant) }
            .mapNotNull { (_, list) ->
                val sorted = list.sortedBy { it.time }
                val last = sorted.last()
                val similar = sorted.filter { Math.abs(it.kurus - last.kurus) <= last.kurus * 0.15 }
                val months = similar.map { monthOf(it.time) }.distinct()
                if (months.size >= 2) Subscription(last.merchant, last.kurus, months.size) else null
            }
            .sortedByDescending { it.kurus }
    }
}
