package com.emir.watchbttest.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Telefona gelen bildirimleri (yalnızca izin listesindeki uygulamalar) cihazdaki geçmişe yazar. */
class NotificationCatcher : NotificationListenerService() {

    override fun onCreate() {
        super.onCreate()
        NotificationStore.init(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (!NotificationStore.isAllowed(sbn.packageName)) return
        val n = sbn.notification ?: return
        // Grup özeti ("3 yeni mesaj") ve devam eden bildirimler (arama, yedekleme) gürültüdür
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        val extras = n.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty()
        NotificationStore.add(sbn.packageName, title, text, sbn.postTime)
    }
}
