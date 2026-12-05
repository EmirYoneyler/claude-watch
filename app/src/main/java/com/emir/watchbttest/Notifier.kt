package com.emir.watchbttest

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** Bildirimler: Claude'un cevapları (Huawei Health saate iletir) ve arka plan servisi. */
object Notifier {

    private const val CH_REPLIES = "claude_replies"
    private const val CH_SERVICE = "claude_service"
    private const val CH_IDEAS = "claude_ideas"
    private const val CH_CALENDAR = "claude_calendar"
    private const val CH_DOCS = "claude_docs"
    private var docId = 7000
    private var reminderId = 6000
    private var ideaId = 5000
    private const val ID_REPLY = 4242
    private const val ID_PREP = 4244
    private const val ID_WATCH = 4245
    private var watchId = 8000
    const val ID_SERVICE = 4243

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_REPLIES, "Claude cevapları", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Claude'un cevapları (saat ekranında da görünür)"
                setSound(null, null) // cevap zaten sesli okunuyor
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_IDEAS, "Fikir Avcısı", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Haberlerden projelerin için çıkan fikirler (saate de gelir)"
                enableVibration(true)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_CALENDAR, "Takvim hatırlatmaları", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Yaklaşan etkinlikler (saate titreşimli gelir)"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 200, 400)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_DOCS, "Belgeler", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Jarvis'in hazırladığı Excel gibi dosyalar (aç / paylaş)"
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, "Arka plan servisi", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Claude'un saatten her an ulaşılabilir kalması için"
                setShowBadge(false)
            }
        )
    }

    /** Claude'un cevabını bildirim olarak gösterir; Huawei Health bunu saate de iletir. */
    fun showReply(context: Context, text: String) {
        val n = NotificationCompat.Builder(context, CH_REPLIES)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Claude")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID_REPLY, n)
        } catch (e: SecurityException) {
            AppLog.log("Bildirim izni yok; cevap saate bildirim olarak gönderilemedi.")
        }
    }

    /** Akşam hazırlık turunun uyarısı; dokununca "Yarına hazırlık" sayfası açılır (orada "hallettim" denir). */
    fun showPrep(context: Context, text: String) {
        val open = PendingIntent.getActivity(
            context, ID_PREP,
            Intent(context, PrepActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, CH_REPLIES)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Yarına hazır mısın?")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID_PREP, n)
        } catch (e: SecurityException) {
            AppLog.log("Bildirim izni yok; hazırlık uyarısı gösterilemedi.")
        }
    }

    /** Nöbet bildirimi (koşul sağlandı ya da kontrol edilemedi); dokununca Nöbet sayfası açılır. Saate de gelir. */
    fun showWatch(context: Context, title: String, text: String) {
        val open = PendingIntent.getActivity(
            context, ID_WATCH,
            Intent(context, NobetActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, CH_REPLIES)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(watchId, n)
            watchId = if (watchId >= 8050) 8000 else watchId + 1
        } catch (e: SecurityException) {
            AppLog.log("Bildirim izni yok; nöbet bildirimi gösterilemedi.")
        }
    }

    /** "Jarvis'e kaydedildi" bildirimi (Paylaş menüsünden). */
    fun showSaved(context: Context, title: String, text: String) {
        val n = NotificationCompat.Builder(context, CH_REPLIES)
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setTimeoutAfter(8000)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(4244, n)
        } catch (e: SecurityException) {
            AppLog.log("Bildirim izni yok; kaydedildi bildirimi gösterilemedi.")
        }
    }

    /** Hazırlanan belge bildirimi: dokununca dosya açılır, "Paylaş" düğmesi paylaşım menüsünü açar. */
    fun showDocument(context: Context, title: String, text: String, uri: String, mime: String) {
        val u = android.net.Uri.parse(uri)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(u, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri("", u)
        val share = Intent.createChooser(send, "Paylaş").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val id = docId++
        val n = NotificationCompat.Builder(context, CH_DOCS)
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(PendingIntent.getActivity(context, id * 2, view, flags))
            .addAction(0, "Aç", PendingIntent.getActivity(context, id * 2, view, flags))
            .addAction(0, "Paylaş", PendingIntent.getActivity(context, id * 2 + 1, share, flags))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (e: SecurityException) {
            AppLog.log("Bildirim izni yok; belge bildirimi gösterilemedi.")
        }
    }

    /** Fikir bildirimi; Huawei Health saate iletir. */
    fun showIdea(context: Context, title: String, text: String, open: Intent? = null) {
        val n = NotificationCompat.Builder(context, CH_IDEAS)
            .setSmallIcon(android.R.drawable.star_on)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(
                if (open == null) openAppIntent(context)
                else PendingIntent.getActivity(context, ideaId, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ideaId++, n)
            if (ideaId > 5050) ideaId = 5000
        } catch (e: SecurityException) {
            AppLog.log("Bildirim izni yok; fikir bildirimi gösterilemedi.")
        }
    }

    /** Yeni uygulama sürümü hazır; dokununca uygulama açılıp güncellemeyi başlatır. */
    fun showUpdate(context: Context, version: Int, notes: String) {
        val pi = PendingIntent.getActivity(
            context, 1,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_UPDATE, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, CH_IDEAS)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Claude Watch güncellemesi hazır (sürüm $version)")
            .setContentText(notes.ifBlank { "Kurmak için dokun." })
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(7000, n)
        } catch (e: SecurityException) {
            AppLog.log("Bildirim izni yok; güncelleme bildirimi gösterilemedi.")
        }
    }

    /** Takvim hatırlatması; titreşimli, Huawei Health saate iletir. */
    fun showReminder(context: Context, title: String, text: String) {
        val n = NotificationCompat.Builder(context, CH_CALENDAR)
            .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVibrate(longArrayOf(0, 400, 200, 400))
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(reminderId++, n)
            if (reminderId > 6050) reminderId = 6000
        } catch (e: SecurityException) {
            AppLog.log("Bildirim izni yok; takvim hatırlatması gösterilemedi.")
        }
    }

    /** Arka plan servisinin sürekli bildirimi. */
    fun serviceNotification(context: Context, status: String): Notification =
        NotificationCompat.Builder(context, CH_SERVICE)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Claude hazır")
            .setContentText(status)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setContentIntent(openAppIntent(context))
            .build()

    private fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
}
