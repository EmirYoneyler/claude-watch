package com.emir.watchbttest.tools

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

private val TR = Locale("tr", "TR")
private val ISTANBUL: TimeZone = TimeZone.getTimeZone("Europe/Istanbul")

/** Günlükteki bir kaydı, kaydı yazan araca sorarak geri alır; sayfa ve sesli araç aynı yolu kullanır. */
object Undoer {

    fun undo(journal: ActionJournal, registry: ToolRegistry?, entry: ActionJournal.Entry): UndoResult {
        if (entry.undone) return UndoResult(false, "Bu işlem zaten geri alınmış.")
        if (entry.blocked) return UndoResult(false, "Bu işlem artık geri alınamaz.")
        val tool = registry?.find(entry.tool) ?: return UndoResult(false, "Bu işlemi geri alacak araç bulunamadı.", retry = true)
        val r = try {
            tool.undo(entry)
        } catch (e: Exception) {
            UndoResult(false, "Geri alınamadı: ${e.message}", retry = true)
        }
        if (r.done) journal.markUndone(entry.id) else if (!r.retry) journal.markBlocked(entry.id)
        return r
    }

    /** Bugünün (Türkiye saati) başlangıcı. */
    fun startOfToday(now: Long = System.currentTimeMillis()): Long =
        Calendar.getInstance(ISTANBUL, TR).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    fun clock(t: Long): String = SimpleDateFormat("HH:mm", TR).apply { timeZone = ISTANBUL }.format(t)

    fun status(e: ActionJournal.Entry): String = when {
        e.undone -> "geri alındı"
        e.blocked -> "geri alınamaz"
        else -> "geri alınabilir"
    }
}

/** "Son yaptığını geri al": günlükteki en yeni geri alınabilir değişikliği tersine çevirir. */
class UndoLastTool(
    private val journal: () -> ActionJournal,
    private val registry: () -> ToolRegistry?,
    private val misunderstandings: (() -> com.emir.watchbttest.learning.MisunderstandingLog)? = null,
) : AssistantTool {
    override val name = "undo_last"
    override val description =
        "Jarvis'in yaptığı son değişikliği geri alır: takvime eklenen/silinen etkinlik, hafıza not dosyasında yapılan " +
            "değişiklik, ana ekran panosu, devredilen iş (henüz başlamadıysa). Emir 'son yaptığını geri al', 'bunu geri al', " +
            "'yanlış oldu' dediğinde çağır; 'bugün ne yaptın' sorusu için changes_today kullan. Belirli bir kaydı geri almak için " +
            "changes_today'deki numarayı entry_id olarak ver, yoksa en yenisi geri alınır. Geri almanın sonucunu (yapıldı ya da " +
            "neden yapılamadığı) Emir'e kısaca söyle. Geri alınan şeyin yeni bir kaydı tutulmaz; ikinci kez geri al denirse bir önceki işlem geri alınır, " +
            "bunu Emir'e söyleyip onayla. Günlük 7 gün tutulur. Uygulamada: Jarvis'in yaptıkları sayfası (ana ekran). " +
            "Geri alma bir yanlış anlama sinyalidir: istek alanına Emir'in geri almaya yol açan asıl isteğini kısaca yaz (yanlış anladım defterine işlenir)."
    override val inputSchema = objectSchema(
        "entry_id" to intProp("changes_today'deki kayıt numarası; boşsa en son geri alınabilir değişiklik"),
        "istek" to stringProp("Emir'in, geri almaya yol açan yanlış anlaşılan asıl isteği (kısa); bilmiyorsan boş"),
    )

    // Sesli komut zaten "geri al" demek; ek onay sorulmaz.
    override fun run(input: JSONObject): String {
        val j = journal()
        val id = input.optLong("entry_id", 0L)
        val entry = if (id > 0) j.find(id) ?: return "$id numaralı kayıt yok (7 günden eski ya da silinmiş olabilir)." else j.lastPending()
            ?: return "Geri alınacak bir değişiklik yok."
        val r = Undoer.undo(j, registry(), entry)
        if (r.done) try {
            misunderstandings?.invoke()?.add(com.emir.watchbttest.learning.MisunderstandingLog.UNDO, input.optString("istek"), entry.tool, entry.summary)
        } catch (e: Exception) { /* defter hatası geri almayı bozmaz */ }
        return (if (r.done) "Geri alındı: ${entry.summary}. " else "Geri alınamadı (${entry.summary}). ") + r.message
    }
}

/** "Bugün neyi değiştirdin": günlüğü okur. */
class ChangesTodayTool(
    private val journal: () -> ActionJournal,
    private val now: () -> Long = System::currentTimeMillis,
) : AssistantTool {
    override val name = "changes_today"
    override val description =
        "Jarvis'in bugün yaptığı değişiklikleri (takvim, hafıza notları, pano, devredilen işler) kayıt numarasıyla listeler. " +
            "Emir 'bugün neleri değiştirdin', 'neler yaptın' dediğinde çağır. all_week=true ise son 7 günü verir."
    override val inputSchema = objectSchema(
        "all_week" to JSONObject().put("type", "boolean").put("description", "true ise bugünle sınırlama, son 7 günü ver"),
    )

    override fun run(input: JSONObject): String {
        val j = journal()
        val from = if (input.optBoolean("all_week")) 0L else Undoer.startOfToday(now())
        val list = j.since(from)
        val scope = if (from == 0L) "Son 7 günde" else "Bugün"
        if (list.isEmpty()) return "$scope Jarvis hiçbir değişiklik yapmadı."
        val day = SimpleDateFormat("d MMM", TR).apply { timeZone = ISTANBUL }
        return "$scope ${list.size} değişiklik (yeniden eskiye):\n" + list.asReversed().joinToString("\n") {
            "- #${it.id} ${day.format(it.time)} ${Undoer.clock(it.time)} | ${it.summary} | ${Undoer.status(it)}"
        }
    }
}
