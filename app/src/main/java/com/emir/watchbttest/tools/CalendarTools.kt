package com.emir.watchbttest.tools

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.emir.watchbttest.CalendarReminders
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private const val MAX_RANGE_DAYS = 7
private const val MAX_EVENTS = 30
private const val MAX_REMINDER_MIN = 40320 // 4 hafta (takvim sağlayıcısının sınırı)
private val TR = Locale("tr", "TR")
private val ISTANBUL: TimeZone = TimeZone.getTimeZone("Europe/Istanbul")

private fun has(app: Context, perm: String) =
    ContextCompat.checkSelfPermission(app, perm) == PackageManager.PERMISSION_GRANTED

private fun fmt(pattern: String, tz: TimeZone = ISTANBUL) =
    SimpleDateFormat(pattern, TR).apply { timeZone = tz; isLenient = false }

private fun parse(pattern: String, s: String): Date? =
    try { fmt(pattern).parse(s.trim()) } catch (e: Exception) { null }

/** Silinecek etkinliğin tüm alanları + hatırlatmaları (geri eklemek için). Okunamazsa null. */
private fun snapshotEvent(app: Context, id: Long, begin: Long): JSONObject? = try {
    var ev: JSONObject? = null
    app.contentResolver.query(
        ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
        arrayOf(
            CalendarContract.Events.CALENDAR_ID, CalendarContract.Events.TITLE, CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.EVENT_LOCATION, CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND,
            CalendarContract.Events.EVENT_TIMEZONE, CalendarContract.Events.ALL_DAY, CalendarContract.Events.RRULE,
            CalendarContract.Events.DURATION
        ), null, null, null
    )?.use { c ->
        if (c.moveToFirst()) {
            ev = JSONObject().put("calendar_id", c.getLong(0)).put("title", c.getString(1).orEmpty())
                .put("dtstart", c.getLong(4)).put("dtend", c.getLong(5)).put("all_day", c.getInt(7) == 1)
            c.getString(2)?.let { ev!!.put("description", it) }
            c.getString(3)?.let { ev!!.put("location", it) }
            c.getString(6)?.let { ev!!.put("timezone", it) }
            c.getString(8)?.takeIf { it.isNotBlank() }?.let { ev!!.put("rrule", it).put("duration", c.getString(9).orEmpty()) }
        }
    }
    ev?.also { e ->
        val rem = JSONArray()
        app.contentResolver.query(
            CalendarContract.Reminders.CONTENT_URI,
            arrayOf(CalendarContract.Reminders.MINUTES, CalendarContract.Reminders.METHOD),
            "${CalendarContract.Reminders.EVENT_ID} = ?", arrayOf(id.toString()), null
        )?.use { c -> while (c.moveToNext()) rem.put(JSONObject().put("minutes", c.getInt(0)).put("method", c.getInt(1))) }
        e.put("reminders", rem).put("lead", CalendarReminders.getLead(app, id, begin))
    }
} catch (e: Exception) {
    null
}

/** "bir gün", "10 dakika" gibi sesli okunacak süre. */
fun spokenLead(min: Int): String = when {
    min <= 0 -> "tam zamanında"
    min % 10080 == 0 -> "${min / 10080} hafta önce"
    min % 1440 == 0 -> "${min / 1440} gün önce"
    min % 60 == 0 -> "${min / 60} saat önce"
    else -> "$min dakika önce"
}

/** Telefondaki takvimden istenen günlerin etkinliklerini (yalnızca başlık ve saat) okur. */
class ListEventsTool(private val app: Context) : AssistantTool {

    override val name = "list_events"
    override val description =
        "Telefondaki Google Takvim'den etkinlikleri okur: 'bugün neyim var', 'yarın program', 'bu hafta ne var'. " +
            "Yalnızca istenen günlerin başlık ve saatini verir; en çok $MAX_RANGE_DAYS gün."
    override val inputSchema = objectSchema(
        "from" to stringProp("Başlangıç günü, yyyy-MM-dd (Türkiye saati). Bugünün tarihini sistem bilgisinden al."),
        "to" to stringProp("İsteğe bağlı bitiş günü (dahil), yyyy-MM-dd; verilmezse sadece from günü"),
        required = listOf("from")
    )

    override fun run(input: JSONObject): String {
        if (!has(app, Manifest.permission.READ_CALENDAR)) {
            return "Takvim izni yok. Emir uygulamayı açıp takvim iznini vermeli."
        }
        val from = parse("yyyy-MM-dd", input.optString("from")) ?: return "Tarih anlaşılamadı (yyyy-MM-dd bekleniyor)."
        val toDay = input.optString("to").takeIf { it.isNotBlank() }
            ?.let { parse("yyyy-MM-dd", it) ?: return "Bitiş tarihi anlaşılamadı." } ?: from

        val cal = Calendar.getInstance(ISTANBUL, TR).apply { time = from }
        val rangeStart = cal.timeInMillis
        val days = (((toDay.time - from.time) / 86_400_000L).toInt() + 1).coerceIn(1, MAX_RANGE_DAYS)
        cal.add(Calendar.DAY_OF_YEAR, days)
        val rangeEnd = cal.timeInMillis
        val firstDay = fmt("yyyy-MM-dd").format(from)
        val lastDay = fmt("yyyy-MM-dd").format(Date(rangeEnd - 1))

        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, rangeStart)
            ContentUris.appendId(it, rangeEnd)
        }.build()
        val lines = mutableListOf<Pair<Long, String>>()
        try {
            // Bilerek yalnızca başlık ve saat çekilir; konum, açıklama, katılımcı Claude'a gitmez.
            app.contentResolver.query(
                uri,
                arrayOf(
                    CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY
                ),
                null, null, "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { c ->
                while (c.moveToNext() && lines.size < MAX_EVENTS) {
                    val title = c.getString(0).orEmpty().ifBlank { "(başlıksız)" }.take(80)
                    val begin = c.getLong(1)
                    val end = c.getLong(2)
                    val allDay = c.getInt(3) == 1
                    if (allDay) {
                        // Tüm gün etkinlikleri UTC gece yarısı olarak tutulur; günü UTC'ye göre bul
                        val day = fmt("yyyy-MM-dd", TimeZone.getTimeZone("UTC")).format(Date(begin))
                        if (day < firstDay || day > lastDay) continue
                        lines += begin to "- $day | tüm gün | $title"
                    } else {
                        lines += begin to "- ${fmt("yyyy-MM-dd HH:mm").format(Date(begin))}-${fmt("HH:mm").format(Date(end))} | $title"
                    }
                }
            }
        } catch (e: Exception) {
            return "Takvim okunamadı: ${e.message}"
        }
        if (lines.isEmpty()) return "$firstDay ile $lastDay arasında etkinlik yok."
        return "$firstDay - $lastDay etkinlikleri:\n" + lines.sortedBy { it.first }.joinToString("\n") { it.second }
    }
}

/** Telefondaki takvimden, başlık ve tarihe göre bulduğu tek bir etkinliği siler (sesli onay ister). */
class DeleteEventTool(private val app: Context) : AssistantTool {

    override val name = "delete_event"
    override val description =
        "Telefondaki takvimden bir etkinliği siler. Etkinliği başlığı ve tarihiyle bulur (gerekirse saatiyle). " +
            "Önce list_events ile doğru etkinliği ve tarihini netleştir. Silmeden önce araç Emir'e sesli onay sorar. " +
            "Başlık ve tarih eşleşmezse ya da birden çok etkinlik eşleşirse hiçbir şey silinmez."
    override val inputSchema = objectSchema(
        "title" to stringProp("Silinecek etkinliğin başlığı (tam eşleşir), ör. 'Alarm 05:30'"),
        "date" to stringProp("Etkinliğin günü, yyyy-MM-dd (Türkiye saati)"),
        "time" to stringProp("İsteğe bağlı başlangıç saati HH:mm; aynı gün aynı başlıkta birden çok etkinlik varsa ver"),
        required = listOf("title", "date")
    )

    override val needsConfirmation = true

    override fun confirmationQuestion(input: JSONObject): String {
        val day = parse("yyyy-MM-dd", input.optString("date")) ?: return "Bu etkinliği takvimden sileyim mi?"
        val dayText = SimpleDateFormat("d MMMM yyyy EEEE", TR).apply { timeZone = ISTANBUL }.format(day)
        val time = input.optString("time").trim().takeIf { it.isNotEmpty() }?.let { " saat $it" }.orEmpty()
        return "${input.optString("title")}, $dayText$time etkinliğini takvimden sileyim mi?"
    }

    override fun run(input: JSONObject): String {
        if (!has(app, Manifest.permission.WRITE_CALENDAR) || !has(app, Manifest.permission.READ_CALENDAR)) {
            return "Takvim izni yok. Emir uygulamayı açıp takvim iznini vermeli."
        }
        val title = input.optString("title").trim()
        if (title.isEmpty()) return "Başlık yok."
        val day = parse("yyyy-MM-dd", input.optString("date")) ?: return "Tarih anlaşılamadı (yyyy-MM-dd bekleniyor)."
        val timeStr = input.optString("time").trim()
        val time = if (timeStr.isEmpty()) null else parse("HH:mm", timeStr) ?: return "Saat anlaşılamadı (HH:mm bekleniyor)."

        val cal = Calendar.getInstance(ISTANBUL, TR).apply { this.time = day }
        val dayStart = cal.timeInMillis
        cal.add(Calendar.DAY_OF_YEAR, 1)
        val dayEnd = cal.timeInMillis

        return try {
            val matches = mutableListOf<Pair<Long, Long>>() // id, başlangıç
            app.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(CalendarContract.Events._ID, CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART),
                "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} < ? AND " +
                    "${CalendarContract.Events.DELETED} = 0 AND ${CalendarContract.Events.ALL_DAY} = 0",
                arrayOf(dayStart.toString(), dayEnd.toString()), null
            )?.use { c ->
                while (c.moveToNext()) {
                    if (!c.getString(1).orEmpty().trim().equals(title, ignoreCase = true)) continue
                    val begin = c.getLong(2)
                    if (time != null && fmt("HH:mm").format(Date(begin)) != fmt("HH:mm").format(time)) continue
                    matches += c.getLong(0) to begin
                }
            }
            when {
                matches.isEmpty() -> "Bu başlık ve tarihte etkinlik bulunamadı; hiçbir şey silinmedi."
                matches.size > 1 -> "Aynı başlık ve günde ${matches.size} etkinlik var (" +
                    matches.joinToString { fmt("HH:mm").format(Date(it.second)) } +
                    "); hiçbiri silinmedi. Saati belirterek tekrar dene."
                else -> {
                    val (id, begin) = matches[0]
                    val backup = snapshotEvent(app, id, begin) // silmeden önce tüm alanlar günlüğe
                    val deleted = app.contentResolver.delete(
                        ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null
                    )
                    if (deleted <= 0) return "Etkinlik silinemedi."
                    CalendarReminders.cancel(app, id, begin)
                    CalendarReminders.rescan(app)
                    if (backup != null) {
                        ActionJournal.init(app).record(
                            name, "Takvimden silindi: $title, ${fmt("d MMM HH:mm").format(Date(begin))}",
                            JSONObject().put("kind", "deleted").put("event", backup)
                        )
                    }
                    "Silindi: $title, ${fmt("d MMMM EEEE HH:mm").format(Date(begin))}."
                }
            }
        } catch (e: Exception) {
            "Etkinlik silinemedi: ${e.message}"
        }
    }

    /** Silinen etkinliği aynı alanlarla yeniden ekler; kimliği değişir, hatırlatmalar yeni kimliğe bağlanır. */
    override fun undo(entry: ActionJournal.Entry): UndoResult {
        if (!has(app, Manifest.permission.WRITE_CALENDAR) || !has(app, Manifest.permission.READ_CALENDAR)) {
            return UndoResult(false, "Takvim izni yok. Emir uygulamayı açıp takvim iznini vermeli.", retry = true)
        }
        val ev = entry.data.optJSONObject("event") ?: return UndoResult(false, "Kayıtta etkinlik bilgisi yok.")
        return try {
            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, ev.getLong("calendar_id"))
                put(CalendarContract.Events.TITLE, ev.optString("title"))
                put(CalendarContract.Events.DTSTART, ev.getLong("dtstart"))
                put(CalendarContract.Events.EVENT_TIMEZONE, ev.optString("timezone").ifBlank { ISTANBUL.id })
                put(CalendarContract.Events.HAS_ALARM, if ((ev.optJSONArray("reminders")?.length() ?: 0) > 0) 1 else 0)
                if (ev.has("description")) put(CalendarContract.Events.DESCRIPTION, ev.optString("description"))
                if (ev.has("location")) put(CalendarContract.Events.EVENT_LOCATION, ev.optString("location"))
                // Tekrarlayan etkinliklerde DTEND yerine DURATION + RRULE verilmeli
                if (ev.has("rrule")) {
                    put(CalendarContract.Events.RRULE, ev.optString("rrule"))
                    put(CalendarContract.Events.DURATION, ev.optString("duration"))
                } else {
                    put(CalendarContract.Events.DTEND, ev.getLong("dtend"))
                }
                if (ev.optBoolean("all_day")) put(CalendarContract.Events.ALL_DAY, 1)
            }
            val uri = app.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                ?: return UndoResult(false, "Etkinlik geri eklenemedi.", retry = true)
            val newId = ContentUris.parseId(uri)
            val rem = ev.optJSONArray("reminders") ?: JSONArray()
            for (i in 0 until rem.length()) {
                val r = rem.getJSONObject(i)
                app.contentResolver.insert(
                    CalendarContract.Reminders.CONTENT_URI,
                    ContentValues().apply {
                        put(CalendarContract.Reminders.EVENT_ID, newId)
                        put(CalendarContract.Reminders.MINUTES, r.getInt("minutes"))
                        put(CalendarContract.Reminders.METHOD, r.optInt("method", CalendarContract.Reminders.METHOD_ALERT))
                    }
                )
            }
            // Kimlik değişti: saate titreşimli hatırlatmayı yeni kimlikle yeniden kur
            CalendarReminders.setLead(app, newId, ev.getLong("dtstart"), ev.optInt("lead", 10))
            CalendarReminders.rescan(app)
            UndoResult(true, "Etkinlik takvime geri eklendi, hatırlatması yeniden kuruldu.")
        } catch (e: Exception) {
            UndoResult(false, "Etkinlik geri eklenemedi: ${e.message}", retry = true)
        }
    }
}

/** Telefondaki takvime etkinlik ekler ve saate titreşimli hatırlatma kurar. */
class AddEventTool(private val app: Context) : AssistantTool {

    override val name = "add_event"
    override val description =
        "Telefondaki takvime etkinlik ekler. ÖNCE Emir'e sesli sor: 'Bunu ne kadar önce hatırlatayım? Bir gün, bir hafta " +
            "ya da 10 dakika önce' ve cevabını reminder_minutes olarak ver (bir gün=1440, bir hafta=10080). " +
            "Başlangıç saatini 'yarın öğleden sonra' gibi ifadelerden kendin çözüp yerel saat olarak ver. " +
            "Araç eklemeden önce saati ve hatırlatmayı Emir'e sesli tekrar ettirip onay alır."
    override val inputSchema = objectSchema(
        "title" to stringProp("Etkinlik başlığı"),
        "start" to stringProp("Başlangıç, yyyy-MM-dd'T'HH:mm (Türkiye yerel saati)"),
        "duration_minutes" to intProp("Süre dakika; verilmezse 60"),
        "reminder_minutes" to intProp("Etkinlikten kaç dakika önce hatırlatılsın (Emir'in cevabı). 10 dakika=10, bir gün=1440"),
        required = listOf("title", "start", "reminder_minutes")
    )

    override val needsConfirmation = true

    override fun confirmationQuestion(input: JSONObject): String {
        val start = parse("yyyy-MM-dd'T'HH:mm", input.optString("start"))
            ?: return "Bu etkinliği takvime ekleyeyim mi?"
        val whenText = SimpleDateFormat("d MMMM EEEE 'saat' HH:mm", TR).apply { timeZone = ISTANBUL }.format(start)
        val lead = spokenLead(input.optInt("reminder_minutes", 10))
        return "${input.optString("title")}, $whenText, hatırlatma $lead. Takvime ekleyeyim mi?"
    }

    override fun run(input: JSONObject): String {
        if (!has(app, Manifest.permission.WRITE_CALENDAR) || !has(app, Manifest.permission.READ_CALENDAR)) {
            return "Takvim izni yok. Emir uygulamayı açıp takvim iznini vermeli."
        }
        val title = input.optString("title").trim().take(120)
        if (title.isEmpty()) return "Başlık yok."
        val start = parse("yyyy-MM-dd'T'HH:mm", input.optString("start"))
            ?: return "Saat anlaşılamadı (yyyy-MM-ddTHH:mm bekleniyor)."
        val duration = input.optInt("duration_minutes", 60).coerceIn(5, 24 * 60)
        val lead = input.optInt("reminder_minutes", 10).coerceIn(0, MAX_REMINDER_MIN)
        val startMs = start.time

        return try {
            val calId = writableCalendarId() ?: return "Yazılabilir takvim bulunamadı."
            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calId)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DTSTART, startMs)
                put(CalendarContract.Events.DTEND, startMs + duration * 60_000L)
                put(CalendarContract.Events.EVENT_TIMEZONE, ISTANBUL.id)
                put(CalendarContract.Events.HAS_ALARM, 1)
            }
            val uri = app.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                ?: return "Etkinlik eklenemedi."
            val eventId = ContentUris.parseId(uri)
            app.contentResolver.insert(
                CalendarContract.Reminders.CONTENT_URI,
                ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, eventId)
                    put(CalendarContract.Reminders.MINUTES, lead)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                }
            )
            CalendarReminders.setLead(app, eventId, startMs, lead)
            CalendarReminders.rescan(app)
            ActionJournal.init(app).record(
                name, "Takvime eklendi: $title, ${fmt("d MMM HH:mm").format(start)}",
                JSONObject().put("kind", "added").put("event_id", eventId).put("dtstart", startMs).put("title", title)
            )
            val whenText = SimpleDateFormat("d MMMM EEEE HH:mm", TR).apply { timeZone = ISTANBUL }.format(start)
            "Eklendi: $title, $whenText. Saate hatırlatma ${spokenLead(lead)}."
        } catch (e: Exception) {
            "Etkinlik eklenemedi: ${e.message}"
        }
    }

    /** Eklenen etkinliği siler (başlığı hâlâ aynıysa); saat hatırlatmasını da kaldırır. */
    override fun undo(entry: ActionJournal.Entry): UndoResult {
        if (!has(app, Manifest.permission.WRITE_CALENDAR) || !has(app, Manifest.permission.READ_CALENDAR)) {
            return UndoResult(false, "Takvim izni yok. Emir uygulamayı açıp takvim iznini vermeli.", retry = true)
        }
        val id = entry.data.optLong("event_id", 0L)
        val begin = entry.data.optLong("dtstart", 0L)
        if (id <= 0) return UndoResult(false, "Kayıtta etkinlik kimliği yok.")
        return try {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
            var title: String? = null
            app.contentResolver.query(
                uri, arrayOf(CalendarContract.Events.TITLE, CalendarContract.Events.DELETED), null, null, null
            )?.use { c -> if (c.moveToFirst() && c.getInt(1) == 0) title = c.getString(0).orEmpty() }
            when {
                title == null -> UndoResult(false, "Etkinlik takvimde artık yok; zaten silinmiş.")
                !title.equals(entry.data.optString("title"), ignoreCase = true) ->
                    UndoResult(false, "Etkinlik sonradan değiştirilmiş; yanlışlıkla silmemek için dokunmadım.")
                app.contentResolver.delete(uri, null, null) <= 0 -> UndoResult(false, "Etkinlik silinemedi.", retry = true)
                else -> {
                    CalendarReminders.cancel(app, id, begin)
                    CalendarReminders.rescan(app)
                    UndoResult(true, "Etkinlik takvimden kaldırıldı.")
                }
            }
        } catch (e: Exception) {
            UndoResult(false, "Etkinlik silinemedi: ${e.message}", retry = true)
        }
    }

    private fun writableCalendarId(): Long? {
        var best: Long? = null
        app.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY),
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR} AND " +
                "${CalendarContract.Calendars.VISIBLE} = 1",
            null, null
        )?.use { c ->
            while (c.moveToNext()) {
                if (best == null) best = c.getLong(0)
                if (c.getInt(1) == 1) return c.getLong(0)
            }
        }
        return best
    }
}
