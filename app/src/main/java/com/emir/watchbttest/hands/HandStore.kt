package com.emir.watchbttest.hands

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Jarvis'in "elleri": Claude'un yazdığı küçük JavaScript betikleri (APK derlemeden eklenir).
 * Düzen, tools/MemoryTool'daki filesDir/memories gibi düz dosyadır:
 *   filesDir/hands/<ad>.js          betik (bir fonksiyon gövdesi; `jarvis` ve `input` değişkenleri hazır)
 *   filesDir/hands/<ad>.json        bildirim: ad, açıklama, girdi şeması, izinli alan adları, isteğe bağlı zamanlama
 *   filesDir/hands/<ad>.state.json  son çalışma, son hata, panel satırları, küçük depo
 *
 * Android'e bağlı değildir (bir klasör alır), bu yüzden birim testle denenir.
 * Bozuk bildirim ya da eksik/aşırı büyük betik varsa el YÜKLENMEZ ([problems] nedenini söyler).
 */
class HandStore(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {

    class Hand(
        val name: String,
        val description: String,
        val inputSchema: JSONObject,
        val domains: List<String>,
        /** "HH:mm" (her gün o saatte) ya da null. */
        val schedule: String?,
        val code: String,
    ) {
        val toolName: String get() = TOOL_PREFIX + name
    }

    class State(
        val lastRun: Long = 0L,
        val lastOk: Boolean = true,
        val lastError: String = "",
        val lastValue: String = "",
        val panel: List<Pair<String, String>> = emptyList(),
        val store: Map<String, String> = emptyMap(),
    )

    class Problem(val name: String, val reason: String)

    private val lock = Any()

    /** Yüklenebilen eller (adı sırayla). Bozuk olanlar atlanır; nedenleri [problems]'te. */
    fun list(): List<Hand> = synchronized(lock) { scan().first }

    /** Yüklenemeyen eller ve nedenleri. */
    fun problems(): List<Problem> = synchronized(lock) { scan().second }

    fun get(name: String): Hand? = list().firstOrNull { it.name == name }

    /** Doğrular ve kaydeder (aynı adlı el varsa değiştirir). Geçersizse [HandException]. */
    fun save(hand: Hand) = synchronized(lock) {
        validate(hand)
        dir.mkdirs()
        atomicWrite(File(dir, hand.name + ".js"), hand.code)
        atomicWrite(File(dir, hand.name + ".json"), manifestJson(hand).toString(2))
    }

    /** Eli ve durumunu siler; var mıydı? */
    fun delete(name: String): Boolean = synchronized(lock) {
        if (!NAME_RE.matches(name)) return false
        val files = listOf(".js", ".json", ".state.json").map { File(dir, name + it) }
        val existed = files.any { it.exists() }
        files.forEach { it.delete() }
        existed
    }

    // ---------- Durum (son çalışma, panel, depo) ----------

    fun state(name: String): State = synchronized(lock) {
        try {
            val f = File(dir, "$name.state.json")
            if (!f.exists()) return State()
            val o = JSONObject(f.readText())
            val pa = o.optJSONArray("panel") ?: JSONArray()
            val st = o.optJSONObject("store") ?: JSONObject()
            State(
                o.optLong("last_run"), o.optBoolean("last_ok", true), o.optString("last_error"), o.optString("last_value"),
                (0 until pa.length()).mapNotNull { pa.optJSONObject(it)?.let { l -> l.optString("label") to l.optString("value") } },
                st.keys().asSequence().associateWith { st.optString(it) }
            )
        } catch (e: Exception) {
            State()
        }
    }

    /** Bir çalışmanın sonucunu yazar. Panel/depo yalnızca başarılı çalışmada güncellenir. */
    fun recordRun(name: String, ok: Boolean, error: String, value: String, panel: List<Pair<String, String>>?, store: Map<String, String>?) =
        synchronized(lock) {
            if (!NAME_RE.matches(name) || !File(dir, "$name.json").exists()) return@synchronized
            val old = state(name)
            val st = State(
                clock(), ok, error.take(300), value.take(MAX_VALUE),
                if (ok && panel != null) panel.take(MAX_PANEL).map { it.first.take(30) to it.second.take(80) } else old.panel,
                if (ok && store != null) limitStore(store) else old.store
            )
            dir.mkdirs()
            atomicWrite(File(dir, "$name.state.json"), JSONObject()
                .put("last_run", st.lastRun).put("last_ok", st.lastOk).put("last_error", st.lastError).put("last_value", st.lastValue)
                .put("panel", JSONArray().also { a -> st.panel.forEach { a.put(JSONObject().put("label", it.first).put("value", it.second)) } })
                .put("store", JSONObject().also { o -> st.store.forEach { (k, v) -> o.put(k, v) } }).toString())
        }

    /** Panele yazan ellerin satırları (Panel widget'ı ve saat bunları pano satırlarının altına ekler). */
    fun panelLines(): List<Pair<String, String>> = list().flatMap { state(it.name).panel }

    /** Bir elin panel satırlarını siler (el çalışınca yeniden yazar). */
    fun clearPanel(name: String) = synchronized(lock) {
        val st = state(name)
        if (st.panel.isNotEmpty() && File(dir, "$name.json").exists()) {
            recordRunKeep(name, st)
        }
    }

    private fun recordRunKeep(name: String, st: State) {
        atomicWrite(File(dir, "$name.state.json"), JSONObject()
            .put("last_run", st.lastRun).put("last_ok", st.lastOk).put("last_error", st.lastError).put("last_value", st.lastValue)
            .put("panel", JSONArray())
            .put("store", JSONObject().also { o -> st.store.forEach { (k, v) -> o.put(k, v) } }).toString())
    }

    /** Zamanlanmış ellerden bugünkü saati geçmiş ve henüz çalışmamış olanlar. */
    fun due(now: Long = clock()): List<Hand> = list().filter { h ->
        val sched = h.schedule ?: return@filter false
        val at = todayAt(sched, now) ?: return@filter false
        now >= at && state(h.name).lastRun < at
    }

    /** Zamanlı ellerin son başarılı çalışmasından brifing satırları (son 18 saat). */
    fun briefingLines(now: Long = clock()): List<String> = list().filter { it.schedule != null }.mapNotNull { h ->
        val st = state(h.name)
        if (!st.lastOk || st.lastValue.isBlank() || now - st.lastRun > 18 * 3_600_000L) null
        else "${h.description.take(40).trimEnd('.')}: ${st.lastValue}"
    }

    // ---------- Doğrulama / dosya ----------

    private fun scan(): Pair<List<Hand>, List<Problem>> {
        val ok = ArrayList<Hand>()
        val bad = ArrayList<Problem>()
        val manifests = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") && !f.name.endsWith(".state.json") }?.sortedBy { it.name }.orEmpty()
        for (m in manifests) {
            val name = m.name.removeSuffix(".json")
            try {
                ok += load(name, m)
            } catch (e: HandException) {
                bad += Problem(name, e.message ?: "bozuk")
            } catch (e: Exception) {
                bad += Problem(name, "bildirim okunamadı")
            }
        }
        // Bildirimi olmayan betikler de bozuk sayılır
        dir.listFiles { f -> f.isFile && f.name.endsWith(".js") }?.forEach { js ->
            val name = js.name.removeSuffix(".js")
            if (manifests.none { it.name == "$name.json" }) bad += Problem(name, "bildirim dosyası yok")
        }
        return ok to bad
    }

    private fun load(name: String, manifest: File): Hand {
        if (!NAME_RE.matches(name)) throw HandException("geçersiz ad")
        val o = try { JSONObject(manifest.readText()) } catch (e: Exception) { throw HandException("bildirim JSON değil") }
        if (o.optString("name") != name) throw HandException("bildirimdeki ad dosya adıyla uyuşmuyor")
        val js = File(dir, "$name.js")
        if (!js.isFile) throw HandException("betik dosyası yok")
        if (js.length() > MAX_CODE * 4L) throw HandException("betik çok büyük")
        val domains = o.opt("domains").let { d ->
            if (d !is JSONArray) throw HandException("izinli alan adları liste değil")
            (0 until d.length()).map { d.opt(it) as? String ?: throw HandException("alan adı metin değil") }
        }
        val schema = o.optJSONObject("input_schema") ?: JSONObject().put("type", "object").put("properties", JSONObject())
        val hand = Hand(name, o.optString("description"), schema, domains, o.optString("schedule").ifBlank { null }, js.readText())
        validate(hand)
        return hand
    }

    private fun manifestJson(h: Hand) = JSONObject()
        .put("name", h.name).put("description", h.description).put("input_schema", h.inputSchema)
        .put("domains", JSONArray(h.domains)).also { if (h.schedule != null) it.put("schedule", h.schedule) }

    private fun atomicWrite(f: File, text: String) {
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
    }

    private fun limitStore(m: Map<String, String>): Map<String, String> =
        m.entries.take(MAX_STORE_KEYS).associate { it.key.take(40) to it.value.take(MAX_STORE_VALUE) }

    class HandException(msg: String) : Exception(msg)

    companion object {
        const val TOOL_PREFIX = "el_"
        const val MAX_CODE = 8000
        const val MAX_DOMAINS = 5
        const val MAX_PANEL = 3
        const val MAX_VALUE = 1500
        const val MAX_STORE_KEYS = 20
        const val MAX_STORE_VALUE = 1000
        val NAME_RE = Regex("[a-z][a-z0-9_]{1,29}")
        private val HOST_RE = Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+")
        private val TIME_RE = Regex("([01]\\d|2[0-3]):[0-5]\\d")

        /** Geçersizse [HandException] (Türkçe, sade neden). */
        fun validate(h: Hand) {
            if (!NAME_RE.matches(h.name)) throw HandException("El adı küçük harf, rakam ve alt çizgiden oluşmalı (en çok 30 karakter, harfle başlamalı).")
            if (h.description.isBlank() || h.description.length > 200) throw HandException("Açıklama boş olamaz, en çok 200 karakter.")
            if (h.code.isBlank()) throw HandException("Betik boş.")
            if (h.code.length > MAX_CODE) throw HandException("Betik en çok $MAX_CODE karakter olabilir.")
            if (h.domains.size > MAX_DOMAINS) throw HandException("En çok $MAX_DOMAINS izinli alan adı olabilir.")
            h.domains.forEach { d ->
                if (!HOST_RE.matches(d) || d.all { it.isDigit() || it == '.' }) throw HandException("Alan adı geçersiz: '$d' (örn. okul.edu.tr; adres, IP ya da yıldız olmaz).")
            }
            if (h.inputSchema.optString("type", "object") != "object") throw HandException("Girdi şeması 'object' türünde olmalı.")
            if (h.schedule != null && !TIME_RE.matches(h.schedule)) throw HandException("Zamanlama 'SS:dd' biçiminde olmalı (örn. 08:00).")
        }

        /** Alan adı izinli mi? Tam eşleşme ya da alt alan adı; IP adresleri hiçbir zaman izinli değildir. */
        fun hostAllowed(host: String, domains: List<String>): Boolean {
            val h = host.lowercase().trimEnd('.')
            if (!HOST_RE.matches(h) || h.all { it.isDigit() || it == '.' }) return false
            return domains.any { d -> h == d || h.endsWith(".$d") }
        }

        /** Bugünün "HH:mm" anı (cihaz saat dilimi). */
        fun todayAt(hhmm: String, now: Long): Long? {
            if (!TIME_RE.matches(hhmm)) return null
            val c = java.util.Calendar.getInstance().apply {
                timeInMillis = now
                set(java.util.Calendar.HOUR_OF_DAY, hhmm.substring(0, 2).toInt()); set(java.util.Calendar.MINUTE, hhmm.substring(3).toInt())
                set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            }
            return c.timeInMillis
        }
    }
}
