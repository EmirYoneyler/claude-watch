package com.emir.watchbttest.commitments

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Söz defteri: filesDir/commitments.json. Her kayıt: kime, ne, son tarih, kaynak, durum.
 * Yalnızca Emir'in kendi verdiği sözün kısa cümlesi saklanır; karşı tarafın mesajı ya da tüm yazı saklanmaz.
 * Dosya yedeklemeden hariçtir (res/xml/backup_rules.xml, data_extraction_rules.xml).
 * Android'e bağlı değil (dosya alır), bu yüzden birim testle denenir.
 */
class CommitmentStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {

    data class Entry(
        val id: Long,
        /** Sözün verildiği kişi ("" = bilinmiyor). */
        val to: String,
        val what: String,
        /** Son tarih (ms); 0 = tarih yok. Yalnızca gün verildiyse günün başlangıcıdır. */
        val due: Long,
        /** "klavye", "sesli", "elle"... */
        val source: String,
        val status: String = OPEN,
        /** Claude emin olmadı: Emir "doğru" demeden brifingde "emin değilim" diye anılır. */
        val verify: Boolean = false,
        val created: Long = 0L,
        val closedAt: Long = 0L,
    ) {
        val open: Boolean get() = status == OPEN
    }

    private val lock = Any()
    private var cache: MutableList<Entry>? = null

    private fun items(): MutableList<Entry> = cache ?: load().also { cache = it }

    /** @return eklenen kayıt; aynı kişiye aynı söz zaten açıksa null. */
    fun add(to: String, what: String, due: Long, source: String, verify: Boolean): Entry? = synchronized(lock) {
        val list = items()
        val t = to.trim().take(60)
        val w = what.trim().take(200)
        if (w.isEmpty()) return null
        val key = CommitmentLogic.norm(t) + "|" + CommitmentLogic.norm(w)
        if (list.any { it.open && CommitmentLogic.norm(it.to) + "|" + CommitmentLogic.norm(it.what) == key }) return null
        val now = clock()
        val e = Entry((list.maxOfOrNull { it.id } ?: 0L) + 1, t, w, due, source.take(20), OPEN, verify, now)
        list += e
        prune(list, now)
        save(list)
        e
    }

    /** Eskiden yeniye. */
    fun all(): List<Entry> = synchronized(lock) { items().toList() }

    fun open(): List<Entry> = all().filter { it.open }

    fun find(id: Long): Entry? = all().firstOrNull { it.id == id }

    /** [name] kişisine verilmiş açık sözler (ad büyük/küçük harf, Türkçe ek ve aksan farkından bağımsız eşleşir). */
    fun openFor(name: String): List<Entry> {
        val n = CommitmentLogic.norm(name)
        if (n.isEmpty()) return emptyList()
        return open().filter { val t = CommitmentLogic.norm(it.to); t.isNotEmpty() && (t.contains(n) || n.contains(t)) }
    }

    /** Kaydı [change] ile günceller; yoksa false. */
    fun update(id: Long, change: (Entry) -> Entry): Boolean = synchronized(lock) {
        val list = items()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return false
        list[i] = change(list[i])
        save(list)
        true
    }

    fun close(id: Long, status: String = DONE): Boolean = update(id) { it.copy(status = status, closedAt = clock()) }

    /** Kapalı bir kaydı yeniden açar (geri alma). */
    fun restore(e: Entry): Boolean = update(e.id) { e }

    fun remove(id: Long): Boolean = synchronized(lock) {
        val list = items()
        val ok = list.removeAll { it.id == id }
        if (ok) save(list)
        ok
    }

    fun clear() = synchronized(lock) {
        items().clear()
        file.delete()
    }

    private fun prune(list: MutableList<Entry>, now: Long) {
        list.removeAll { !it.open && it.closedAt in 1 until now - CLOSED_KEEP_MS }
        while (list.size > MAX_ITEMS) list.removeAt(0)
    }

    private fun load(): MutableList<Entry> = try {
        if (!file.exists()) mutableListOf() else {
            val arr = JSONArray(file.readText())
            MutableList(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                Entry(o.optLong("id"), o.optString("to"), o.optString("what"), o.optLong("due"), o.optString("src"),
                    o.optString("st", OPEN), o.optBoolean("verify"), o.optLong("created"), o.optLong("closed"))
            }
        }
    } catch (e: Exception) {
        mutableListOf()
    }

    private fun save(list: List<Entry>) {
        try {
            file.parentFile?.mkdirs()
            val arr = JSONArray()
            list.forEach {
                arr.put(JSONObject().put("id", it.id).put("to", it.to).put("what", it.what).put("due", it.due).put("src", it.source)
                    .put("st", it.status).put("verify", it.verify).put("created", it.created).put("closed", it.closedAt))
            }
            val tmp = File(file.path + ".tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        } catch (e: Exception) {
            // Kayıt başarısızsa bellekteki liste yine de çalışır
        }
    }

    companion object {
        const val OPEN = "acik"
        const val DONE = "yapildi"
        const val DROPPED = "vazgecildi"
        const val CLOSED_KEEP_MS = 30L * 24 * 60 * 60 * 1000
        private const val MAX_ITEMS = 500

        @Volatile private var shared: CommitmentStore? = null
        fun get(context: Context): CommitmentStore =
            shared ?: synchronized(this) {
                shared ?: CommitmentStore(File(context.applicationContext.filesDir, "commitments.json")).also { shared = it }
            }
    }
}

/**
 * Klavyeyle yazılan metinlerden yalnızca "söz gibi duran" cümleler burada gece turunu bekler (filesDir/commitment_inbox.json).
 * Diğer cümleler hiçbir yere yazılmaz. 36 saat sonra silinir.
 */
class CommitmentInbox(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {

    class Item(val time: Long, val source: String, val sentence: String)

    private val lock = Any()

    /** [text] içinden söz gibi duran cümleleri saklar; saklanan cümle sayısını döndürür. */
    fun addFrom(source: String, text: String): Int = synchronized(lock) {
        val found = CommitmentLogic.promiseSentences(text)
        if (found.isEmpty()) return 0
        val now = clock()
        val list = load().filter { now - it.time < KEEP_MS }.toMutableList()
        found.forEach { s -> if (list.none { it.sentence == s }) list += Item(now, source, s) }
        while (list.size > MAX_ITEMS) list.removeAt(0)
        save(list)
        found.size
    }

    fun items(): List<Item> = synchronized(lock) { load().filter { clock() - it.time < KEEP_MS } }

    /** Gece turu işledikten sonra: [upTo] ve öncesindekileri siler (sonradan eklenenler kalır). */
    fun removeUpTo(upTo: Long) = synchronized(lock) {
        val rest = load().filter { it.time > upTo }
        if (rest.isEmpty()) file.delete() else save(rest)
    }

    fun clear() = synchronized(lock) { file.delete() }

    private fun load(): List<Item> = try {
        if (!file.exists()) emptyList() else JSONArray(file.readText()).let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { Item(it.optLong("t"), it.optString("src"), it.optString("s")) }
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun save(list: List<Item>) {
        try {
            file.parentFile?.mkdirs()
            val arr = JSONArray()
            list.forEach { arr.put(JSONObject().put("t", it.time).put("src", it.source).put("s", it.sentence)) }
            file.writeText(arr.toString())
        } catch (e: Exception) {
            // sessiz
        }
    }

    companion object {
        const val KEEP_MS = 36L * 60 * 60 * 1000
        private const val MAX_ITEMS = 60

        @Volatile private var shared: CommitmentInbox? = null
        fun get(context: Context): CommitmentInbox =
            shared ?: synchronized(this) {
                shared ?: CommitmentInbox(File(context.applicationContext.filesDir, "commitment_inbox.json")).also { shared = it }
            }
    }
}
