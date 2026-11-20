package com.emir.watchbttest

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * Yaklaşan etkinliklerden önce saate titreşimli bildirim. Bekçi (Watchdog) her çalıştığında ve
 * etkinlik eklenince [rescan] önümüzdeki günlerin etkinliklerini (yalnızca başlık ve saat) okuyup
 * alarm kurar. Emir'in etkinlik eklerken seçtiği hatırlatma süresi saklanır; seçilmemişse 10 dakika.
 */
object CalendarReminders {

    private const val DEFAULT_LEAD_MIN = 10
    private const val WINDOW_DAYS = 8
    private const val MAX_STORED = 100
    private const val ACTION = "com.emir.watchbttest.CALENDAR_REMINDER"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("calendar_reminders", Context.MODE_PRIVATE)

    private fun key(eventId: Long, begin: Long) = "$eventId@$begin"

    fun setLead(c: Context, eventId: Long, begin: Long, leadMin: Int) = synchronized(this) {
        val p = prefs(c)
        val now = System.currentTimeMillis()
        val ed = p.edit()
        // Geçmiş etkinliklerin kayıtlarını temizle, şişmesin
        p.all.keys.filter { (it.substringAfter('@').toLongOrNull() ?: 0L) < now - 86_400_000L }.forEach { ed.remove(it) }
        if (p.all.size < MAX_STORED) ed.putInt(key(eventId, begin), leadMin)
        ed.apply()
    }

    /** Etkinlik için seçilmiş hatırlatma süresi (dakika); seçilmemişse varsayılan. */
    fun getLead(c: Context, eventId: Long, begin: Long): Int =
        prefs(c).getInt(key(eventId, begin), DEFAULT_LEAD_MIN)

    /** Etkinlik silinince/geri alınınca onun için kurulmuş alarmı ve süre kaydını kaldırır. */
    fun cancel(c: Context, eventId: Long, begin: Long) = synchronized(this) {
        val ctx = c.applicationContext
        prefs(ctx).edit().remove(key(eventId, begin)).apply()
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return@synchronized
        val pi = PendingIntent.getBroadcast(
            ctx, key(eventId, begin).hashCode(), Intent(ctx, CalendarReminderReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        )
        if (pi != null) { am.cancel(pi); pi.cancel() }
    }

    fun rescan(context: Context) {
        val c = context.applicationContext
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val p = prefs(c)
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now)
            ContentUris.appendId(it, now + WINDOW_DAYS * 86_400_000L)
        }.build()
        try {
            c.contentResolver.query(
                uri,
                arrayOf(
                    CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY
                ),
                null, null, "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cur ->
                var count = 0
                while (cur.moveToNext() && count < 60) {
                    if (cur.getInt(3) == 1) continue // tüm gün etkinliklerine saat başı hatırlatma anlamsız
                    val eventId = cur.getLong(0)
                    val title = cur.getString(1).orEmpty().ifBlank { "Etkinlik" }.take(80)
                    val begin = cur.getLong(2)
                    val lead = p.getInt(key(eventId, begin), DEFAULT_LEAD_MIN)
                    val trigger = begin - lead * 60_000L
                    if (trigger <= now) continue
                    val i = Intent(c, CalendarReminderReceiver::class.java).setAction(ACTION)
                        .putExtra("title", title).putExtra("begin", begin).putExtra("lead", lead)
                    val pi = PendingIntent.getBroadcast(
                        c, key(eventId, begin).hashCode(), i,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
                    count++
                }
            }
        } catch (e: Exception) {
            AppLog.log("Takvim hatırlatmaları kurulamadı: ${e.message}")
        }
    }
}

/** Alarm vakti gelince saate (telefon bildirimi olarak) titreşimli hatırlatma gösterir. */
class CalendarReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("title") ?: return
        val begin = intent.getLongExtra("begin", 0L)
        val lead = intent.getIntExtra("lead", 10)
        val at = java.text.SimpleDateFormat("HH:mm", java.util.Locale("tr", "TR"))
            .apply { timeZone = java.util.TimeZone.getTimeZone("Europe/Istanbul") }.format(java.util.Date(begin))
        Notifier.createChannels(context)
        Notifier.showReminder(context, title, "Saat $at (${com.emir.watchbttest.tools.spokenLead(lead)} hatırlatma)")
    }
}
