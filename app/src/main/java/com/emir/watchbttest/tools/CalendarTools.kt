package com.emir.watchbttest.tools

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.emir.watchbttest.CalendarReminders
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
            val whenText = SimpleDateFormat("d MMMM EEEE HH:mm", TR).apply { timeZone = ISTANBUL }.format(start)
            "Eklendi: $title, $whenText. Saate hatırlatma ${spokenLead(lead)}."
        } catch (e: Exception) {
            "Etkinlik eklenemedi: ${e.message}"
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
