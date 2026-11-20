package com.emir.watchbttest.tools

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Jarvis'in yaptığı her değişikliğin ("işlem günlüğü") kaydı: takvim etkinliği ekleme/silme, hafıza notu
 * değiştirme, pano kurma, işi devretme. Her kayıtta işlemi tersine çevirecek bilgi ([Entry.data]) durur;
 * geri alma işini kaydı yazan araç yapar ([AssistantTool.undo]). Kayıtlar 7 gün tutulur.
 *
 * Android'e bağlı değildir: bir dosya alır (filesDir/action_journal.json), bu yüzden birim testle denenir.
 * Gizlilik: hafıza notlarının eski hâli de burada durur; "unut" ve not silme işlemleri [purge] ile günlüğü de temizler.
 */
class ActionJournal(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {

    class Entry(
        val id: Long,
        val time: Long,
        /** Kaydı yazan aracın adı (geri alma için bu araca sorulur). */
        val tool: String,
        /** Emir'e okunacak/gösterilecek tek cümle, ör. "Takvime eklendi: Diş randevusu". */
        val summary: String,
        /** Geri alma bilgisi (aracın kendi biçimi). */
        val data: JSONObject,
        val undone: Boolean = false,
        /** Geri alınması artık mümkün değil (ör. iş işlenmeye başladı). */
        val blocked: Boolean = false,
    ) {
        val pending: Boolean get() = !undone && !blocked
        internal fun toJson(): JSONObject = JSONObject().put("id", id).put("time", time).put("tool", tool)
            .put("summary", summary).put("data", data).put("undone", undone).put("blocked", blocked)

        internal companion object {
            fun fromJson(o: JSONObject) = Entry(
                o.optLong("id"), o.optLong("time"), o.optString("tool"), o.optString("summary"),
                o.optJSONObject("data") ?: JSONObject(), o.optBoolean("undone"), o.optBoolean("blocked")
            )
        }
    }

    private val lock = Any()

    /** Yeni kayıt ekler; 7 günden eski ve fazla kayıtları atar. */
    fun record(tool: String, summary: String, data: JSONObject): Entry = synchronized(lock) {
        val list = load().toMutableList()
        val e = Entry((list.maxOfOrNull { it.id } ?: 0L) + 1, clock(), tool, summary.take(200), data)
        list += e
        save(list)
        e
    }

    /** Eskiden yeniye sıralı geçerli kayıtlar. */
    fun entries(): List<Entry> = synchronized(lock) { load() }

    fun find(id: Long): Entry? = entries().firstOrNull { it.id == id }

    /** Geri alınabilecek en yeni kayıt. */
    fun lastPending(): Entry? = entries().lastOrNull { it.pending }

    /** [since] anından sonraki kayıtlar. */
    fun since(since: Long): List<Entry> = entries().filter { it.time >= since }

    fun markUndone(id: Long) = update(id) { Entry(it.id, it.time, it.tool, it.summary, it.data, undone = true, blocked = false) }

    fun markBlocked(id: Long) = update(id) { Entry(it.id, it.time, it.tool, it.summary, it.data, undone = false, blocked = true) }

    /** [tool] aracının [match] diyen kayıtlarını siler; silinen sayısını döndürür. */
    fun purge(tool: String, match: (Entry) -> Boolean = { true }): Int = synchronized(lock) {
        val list = load()
        val keep = list.filterNot { it.tool == tool && match(it) }
        if (keep.size != list.size) save(keep)
        list.size - keep.size
    }

    fun clear() = synchronized(lock) { save(emptyList()) }

    private fun update(id: Long, change: (Entry) -> Entry) = synchronized(lock) {
        save(load().map { if (it.id == id) change(it) else it })
    }

    private fun load(): List<Entry> {
        val all = try {
            if (!file.exists()) emptyList() else JSONArray(file.readText()).let { a ->
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Entry::fromJson) }
            }
        } catch (e: Exception) {
            emptyList()
        }
        val cutoff = clock() - KEEP_MS
        return all.filter { it.time >= cutoff }.takeLast(MAX_ENTRIES)
    }

    private fun save(list: List<Entry>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONArray().also { a -> list.forEach { a.put(it.toJson()) } }.toString())
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }

    companion object {
        const val KEEP_MS = 7L * 24 * 60 * 60 * 1000
        const val MAX_ENTRIES = 200

        @Volatile
        var shared: ActionJournal? = null
            private set

        /** Uygulama klasöründeki (filesDir/action_journal.json) ortak günlük. */
        fun init(context: android.content.Context): ActionJournal =
            shared ?: synchronized(this) {
                shared ?: ActionJournal(File(context.applicationContext.filesDir, "action_journal.json")).also { shared = it }
            }
    }
}

/** Bir geri alma denemesinin sonucu. [retry] true ise başarısızlık geçici (izin, ağ); kayıt yeniden denenebilir kalır. */
class UndoResult(val done: Boolean, val message: String, val retry: Boolean = false)
