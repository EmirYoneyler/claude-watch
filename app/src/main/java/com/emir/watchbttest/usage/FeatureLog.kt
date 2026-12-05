package com.emir.watchbttest.usage

import android.content.Context
import java.io.File

/**
 * Özellik karnesi: her araç çağrısı için tek satır (zaman, araç adı, başarılı/hatalı, ses/yazı).
 * Konuşma içeriği, araç girdisi ya da çıktısı ASLA kaydedilmez; yalnızca araç adı ve sayı.
 * Dosya filesDir'de kalır, telefondan çıkmaz. Satır biçimi: `zaman<TAB>araç<TAB>1|0<TAB>voice|text`.
 */
object FeatureLog {

    const val VOICE = "voice"
    const val TEXT = "text"

    /** Refleks katmanının (Claude'a gitmeden cevaplanan komut) sayaç kaydı; araç listesinde görünmez. */
    const val REFLEX = "refleks"

    /** Görüşme başında hızlı modelden büyük modele geçildi; araç değil sayaçtır, araç listesinde görünmez. */
    const val MODEL_SWITCH = "model_switch"

    /** Araç olmayan sayaç kayıtları: araç satırlarına, çağrı ve hata sayılarına karışmaz. */
    private val COUNTERS = setOf(REFLEX, MODEL_SWITCH)

    /** Elin zamanlanmış/sayfadan çalışması (Claude araç olarak çağırınca el_<ad> yazılır); yalnızca sayaç. */
    const val HAND_AUTO = "el_otomatik"

    /** Kayıtlar bu kadar gün tutulur (ekran son 7 günü gösterir; karne için iki haftalık veri kalsın). */
    const val RETENTION_DAYS = 14
    private const val MAX_LINES = 5000
    private const val DAY_MS = 24L * 60 * 60 * 1000

    class Entry(val time: Long, val tool: String, val ok: Boolean, val channel: String)

    private var file: File? = null
    private var toolsFile: File? = null
    private val entries = mutableListOf<Entry>()

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val dir = context.applicationContext.filesDir
        init(File(dir, "feature_log.tsv"), File(dir, "feature_tools.txt"))
    }

    /** Testler için: dosyaları doğrudan verir (yeniden çağrılırsa baştan yükler). */
    @Synchronized
    fun init(logFile: File, knownToolsFile: File) {
        file = logFile
        toolsFile = knownToolsFile
        entries.clear()
        try {
            if (logFile.exists()) logFile.readLines().forEach { parse(it)?.let(entries::add) }
        } catch (e: Exception) {
            entries.clear()
        }
        if (prune()) rewrite()
    }

    /** Tek bir araç çağrısını kaydeder. [tool] yalnızca araç adıdır. */
    @Synchronized
    fun record(tool: String, ok: Boolean, channel: String, time: Long = System.currentTimeMillis()) {
        val f = file ?: return
        val e = Entry(time, clean(tool), ok, if (channel == TEXT) TEXT else VOICE)
        entries += e
        try {
            if (prune()) rewrite() else f.appendText(line(e) + "\n")
        } catch (ex: Exception) {
            // Ölçüm başarısızsa asıl işi bozma
        }
    }

    /** Son [days] günde araç başına çağrı sayısı (başarılı + hatalı). */
    @Synchronized
    fun counts(days: Int = 7, now: Long = System.currentTimeMillis()): Map<String, Int> {
        val since = now - days * DAY_MS
        return entries.filter { it.time >= since && it.tool !in COUNTERS }.groupingBy { it.tool }.eachCount()
    }

    /** Son [days] günde araç başına hatalı çağrı sayısı. */
    @Synchronized
    fun errorCounts(days: Int = 7, now: Long = System.currentTimeMillis()): Map<String, Int> {
        val since = now - days * DAY_MS
        return entries.filter { it.time >= since && !it.ok && it.tool !in COUNTERS }.groupingBy { it.tool }.eachCount()
    }

    /** Son [days] günde ses / yazı oturumu başına toplam çağrı. */
    @Synchronized
    fun channelCounts(days: Int = 7, now: Long = System.currentTimeMillis()): Map<String, Int> {
        val since = now - days * DAY_MS
        return entries.filter { it.time >= since && it.tool !in COUNTERS }.groupingBy { it.channel }.eachCount()
    }

    /** Son [days] günde Claude'a gitmeden refleksle cevaplanan komut sayısı. */
    @Synchronized
    fun reflexCount(days: Int = 7, now: Long = System.currentTimeMillis()): Int {
        val since = now - days * DAY_MS
        return entries.count { it.time >= since && it.tool == REFLEX }
    }

    /** Son [days] günde görüşme başında büyük modele geçiş sayısı. */
    @Synchronized
    fun modelSwitchCount(days: Int = 7, now: Long = System.currentTimeMillis()): Int {
        val since = now - days * DAY_MS
        return entries.count { it.time >= since && it.tool == MODEL_SWITCH }
    }

    /** Bilinen araç adlarını saklar; ekran, hiç çağrılmayanları bununla bulur. */
    @Synchronized
    fun setKnownTools(names: Collection<String>) {
        try {
            toolsFile?.writeText(names.map(::clean).distinct().sorted().joinToString("\n"))
        } catch (e: Exception) {
        }
    }

    @Synchronized
    fun knownTools(): List<String> = try {
        toolsFile?.takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    /**
     * Ekran satırları: bilinen her araç + kayıtlı ama artık bilinmeyen araçlar.
     * Az çağrılandan çok çağrılana doğru değil; çok çağrılan üstte, hiç çağrılmayanlar en altta.
     */
    fun rows(days: Int = 7, now: Long = System.currentTimeMillis()): List<Pair<String, Int>> {
        val c = counts(days, now)
        val names = (knownTools() + c.keys).distinct()
        return names.map { it to (c[it] ?: 0) }.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
    }

    @Synchronized
    fun clear() {
        entries.clear()
        file?.delete()
    }

    private fun clean(s: String) = s.replace(Regex("[\\t\\r\\n]"), " ").take(60)

    private fun line(e: Entry) = "${e.time}\t${e.tool}\t${if (e.ok) 1 else 0}\t${e.channel}"

    private fun parse(l: String): Entry? {
        val p = l.split('\t')
        if (p.size < 4) return null
        val t = p[0].toLongOrNull() ?: return null
        return Entry(t, p[1], p[2] == "1", if (p[3] == TEXT) TEXT else VOICE)
    }

    /** @return true: eski/fazla satırlar atıldı, dosya yeniden yazılmalı. */
    private fun prune(): Boolean {
        val cutoff = System.currentTimeMillis() - RETENTION_DAYS * DAY_MS
        var changed = entries.removeAll { it.time < cutoff }
        while (entries.size > MAX_LINES) { entries.removeAt(0); changed = true }
        return changed
    }

    private fun rewrite() {
        try {
            file?.writeText(entries.joinToString("") { line(it) + "\n" })
        } catch (e: Exception) {
        }
    }
}
