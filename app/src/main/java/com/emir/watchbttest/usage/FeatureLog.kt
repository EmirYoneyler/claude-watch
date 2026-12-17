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

    /** Güncelleme kurulumu sistem tarafından reddedildi (geliştirici doğrulaması vb.); sayaçtır, araç değil. */
    const val UPDATE_FAIL = "guncelleme_kurulamadi"

    /** Araç olmayan sayaç kayıtları: araç satırlarına, çağrı ve hata sayılarına karışmaz. */
    private val COUNTERS = setOf(REFLEX, MODEL_SWITCH, UPDATE_FAIL)

    /** Olay kapısının açtığı aramalar: kaynak başına `olay_ara:<kaynak>` yazılır; araç satırlarına karışmaz. */
    const val EVENT_CALL_PREFIX = "olay_ara:"

    private fun isCounter(tool: String) = tool in COUNTERS || tool.startsWith(EVENT_CALL_PREFIX)

    /** Elin zamanlanmış/sayfadan çalışması (Claude araç olarak çağırınca el_<ad> yazılır); yalnızca sayaç. */
    const val HAND_AUTO = "el_otomatik"

    /** Kayıtlar bu kadar gün tutulur (ekran son 7 günü gösterir; karne için iki haftalık veri kalsın). */
    const val RETENTION_DAYS = 14
    private const val MAX_LINES = 5000
    private const val DAY_MS = 24L * 60 * 60 * 1000

    class Entry(val time: Long, val tool: String, val ok: Boolean, val channel: String)

    private var file: File? = null
    private var toolsFile: File? = null
    private var metricsFile: File? = null
    private val metrics = mutableListOf<Metric>()
    private val entries = mutableListOf<Entry>()

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val dir = context.applicationContext.filesDir
        init(File(dir, "feature_log.tsv"), File(dir, "feature_tools.txt"), File(dir, "voice_metrics.tsv"))
    }

    /** Testler için: dosyaları doğrudan verir (yeniden çağrılırsa baştan yükler). */
    @Synchronized
    fun init(logFile: File, knownToolsFile: File, metricsFile: File? = null) {
        file = logFile
        toolsFile = knownToolsFile
        this.metricsFile = metricsFile ?: File(logFile.parentFile, "voice_metrics.tsv")
        loadMetrics()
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
        return entries.filter { it.time >= since && !isCounter(it.tool) }.groupingBy { it.tool }.eachCount()
    }

    /** Son [days] günde araç başına hatalı çağrı sayısı. */
    @Synchronized
    fun errorCounts(days: Int = 7, now: Long = System.currentTimeMillis()): Map<String, Int> {
        val since = now - days * DAY_MS
        return entries.filter { it.time >= since && !it.ok && !isCounter(it.tool) }.groupingBy { it.tool }.eachCount()
    }

    /** Son [days] günde ses / yazı oturumu başına toplam çağrı. */
    @Synchronized
    fun channelCounts(days: Int = 7, now: Long = System.currentTimeMillis()): Map<String, Int> {
        val since = now - days * DAY_MS
        return entries.filter { it.time >= since && !isCounter(it.tool) }.groupingBy { it.channel }.eachCount()
    }

    /** Son [days] günde Claude'a gitmeden refleksle cevaplanan komut sayısı. */
    @Synchronized
    fun reflexCount(days: Int = 7, now: Long = System.currentTimeMillis()): Int {
        val since = now - days * DAY_MS
        return entries.count { it.time >= since && it.tool == REFLEX }
    }

    /** Bugün (yerel gün) olay kapısının açtığı arama sayısı; [source] verilirse yalnızca o kaynak. */
    @Synchronized
    fun eventCallsToday(now: Long = System.currentTimeMillis(), source: String? = null): Int {
        val start = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        return entries.count { it.time >= start && it.tool.startsWith(EVENT_CALL_PREFIX) && (source == null || it.tool == clean(EVENT_CALL_PREFIX + source)) }
    }

    /** Son [days] günde kaynak başına olay kapısı arama sayısı. */
    @Synchronized
    fun eventCallCounts(days: Int = 7, now: Long = System.currentTimeMillis()): Map<String, Int> {
        val since = now - days * DAY_MS
        return entries.filter { it.time >= since && it.tool.startsWith(EVENT_CALL_PREFIX) }
            .groupingBy { it.tool.removePrefix(EVENT_CALL_PREFIX) }.eachCount()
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
        clearMetrics()
    }

    // ---------- Ses ölçümü (canlı ses karşılaştırması) ----------

    /** Sen sustun → Jarvis'in ilk sesi (milisaniye). */
    const val M_FIRST_SOUND = "ilk_ses_ms"

    /** Jarvis konuşurken araya girme: canlı modelde yerelde duyulan (deneme) ve sunucunun kabul ettiği (başarılı) sayısı. */
    const val M_BARGE_TRY = "araya_girme_deneme"
    const val M_BARGE_OK = "araya_girme_basarili"

    /** Araç çekmecesi karşılaştırması: istek başına toplam girdi jetonu ve metnin ilk parçasının süresi (ms); sonuna yol eklenir (cekmece/tam). */
    const val M_TURN_INPUT = "girdi_jeton_"
    const val M_FIRST_REPLY = "ilk_cevap_ms_"

    /** Çekmeceden araç aramak için yapılan ek adım sayısı. */
    const val M_DRAWER_LOOKUP = "cekmece_arama"

    /** Hangi ses katmanı: eski döngü (ses tanıma + Claude + TTS) ya da canlı ses. */
    const val ENGINE_CLASSIC = "klasik"
    const val ENGINE_LIVE = "canli"

    class Metric(val time: Long, val name: String, val value: Long, val engine: String)

    class MetricSummary(val count: Int, val median: Long, val max: Long)

    /** Ölçüm kaydı: yalnızca süre/sayı ve hangi katman; konuşma içeriği yok. */
    @Synchronized
    fun recordMetric(name: String, value: Long, engine: String, time: Long = System.currentTimeMillis()) {
        val f = metricsFile ?: return
        val m = Metric(time, clean(name), value, if (engine == ENGINE_LIVE) ENGINE_LIVE else ENGINE_CLASSIC)
        metrics += m
        try {
            val cutoff = System.currentTimeMillis() - RETENTION_DAYS * DAY_MS
            if (metrics.removeAll { it.time < cutoff } || metrics.size > MAX_LINES) {
                while (metrics.size > MAX_LINES) metrics.removeAt(0)
                f.writeText(metrics.joinToString("") { metricLine(it) + "\n" })
            } else f.appendText(metricLine(m) + "\n")
        } catch (ex: Exception) {
            // Ölçüm başarısızsa asıl işi bozma
        }
    }

    /** Son [days] günde [name] ölçümünün [engine] için özeti; kayıt yoksa null. */
    @Synchronized
    fun metricSummary(name: String, engine: String, days: Int = 7, now: Long = System.currentTimeMillis()): MetricSummary? {
        val since = now - days * DAY_MS
        val v = metrics.filter { it.time >= since && it.name == name && it.engine == engine }.map { it.value }.sorted()
        if (v.isEmpty()) return null
        return MetricSummary(v.size, v[v.size / 2], v.last())
    }

    /** Son [days] günde [name] ölçümünün toplamı (sayaç türü ölçümler için). */
    @Synchronized
    fun metricTotal(name: String, engine: String, days: Int = 7, now: Long = System.currentTimeMillis()): Long {
        val since = now - days * DAY_MS
        return metrics.filter { it.time >= since && it.name == name && it.engine == engine }.sumOf { it.value }
    }

    @Synchronized
    fun metricCount(): Int = metrics.size

    @Synchronized
    fun clearMetrics() {
        metrics.clear()
        metricsFile?.delete()
    }

    private fun metricLine(m: Metric) = "${m.time}\t${m.name}\t${m.value}\t${m.engine}"

    private fun loadMetrics() {
        metrics.clear()
        try {
            metricsFile?.takeIf { it.exists() }?.readLines()?.forEach { l ->
                val p = l.split('\t')
                val t = p.getOrNull(0)?.toLongOrNull()
                val v = p.getOrNull(2)?.toLongOrNull()
                if (p.size >= 4 && t != null && v != null) metrics += Metric(t, p[1], v, p[3])
            }
        } catch (e: Exception) {
            metrics.clear()
        }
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
