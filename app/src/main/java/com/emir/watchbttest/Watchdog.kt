package com.emir.watchbttest

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.emir.watchbttest.ideas.IdeaInbox

/**
 * Bekçi: Xiaomi gibi telefonlar arka plan servisini zamanla kapatabiliyor; o zaman fikir kutusu
 * kontrol edilmiyor ve Claude seni aramıyor. Bu alıcı 30 dakikada bir (ve telefon açılınca)
 * servisi yeniden ayağa kaldırır, fikir kutusuna bakar ve yaklaşan etkinlik hatırlatmalarını yeniden kurar.
 */
class Watchdog : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        try {
            AppLog.log("Bekçi: ${intent.action?.substringAfterLast('.') ?: "kontrol"}")
            AssistantService.start(context)
            schedule(context)
            com.emir.watchbttest.events.EventGate.start(context)
            IdeaInbox.init(context)
            IdeaInbox.checkNow(context)
            CalendarReminders.rescan(context)
            Updater.checkInBackground(context)
        } catch (e: Exception) {
            AppLog.log("Bekçi hatası: ${e.message}")
        } finally {
            pending.finish()
        }
    }

    companion object {
        private const val ACTION = "com.emir.watchbttest.WATCHDOG"

        /** 30 dakikada bir tekrar eden, pil dostu (kesin olmayan) alarmı kurar. Tekrar çağırmak zararsız. */
        fun schedule(context: Context) {
            val am = context.getSystemService(AlarmManager::class.java) ?: return
            val pi = PendingIntent.getBroadcast(
                context, 77, Intent(context, Watchdog::class.java).setAction(ACTION),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_HALF_HOUR,
                AlarmManager.INTERVAL_HALF_HOUR, pi
            )
        }
    }
}
