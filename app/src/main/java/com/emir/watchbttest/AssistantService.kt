package com.emir.watchbttest

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Ön plan servisi. Uygulamayı arka planda (ekran kapalıyken) ayakta ve internete
 * bağlı tutar. Bu olmadan Xiaomi gibi telefonlar birkaç dakika sonra uygulamanın
 * internetini keser ve Claude'a ulaşılamaz. Saatten gelen "Konuş" isteğini
 * dinleyebilmek için de gerekli.
 */
class AssistantService : Service() {

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
        val n = Notifier.serviceNotification(this, "Saatten Claude'u arayabilirsin")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifier.ID_SERVICE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notifier.ID_SERVICE, n)
        }
        VoiceSession.init(this)
        DreamWorker.schedule(this)
        com.emir.watchbttest.prep.PrepWorker.schedule(this)
        com.emir.watchbttest.watches.WatchWorker.schedule(this)
        WatchLink.init(this)
        WatchLink.autoConnect(this)   // izin daha önce verildiyse saate kendiliğinden bağlanır
        com.emir.watchbttest.ideas.IdeaInbox.start(this)
        AppLog.log("Arka plan servisi çalışıyor (sürüm ${BuildConfig.VERSION_CODE}).")
        Watchdog.schedule(this)
        Thread { CalendarReminders.rescan(this) }.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        com.emir.watchbttest.ideas.IdeaInbox.stop()
        AppLog.log("Arka plan servisi durdu.")
        super.onDestroy()
    }

    companion object {
        /** Servisi başlatır. Uygulama ön plandayken çağrılmalı (Android kuralı). */
        fun start(context: Context) {
            try {
                val i = Intent(context, AssistantService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
                else context.startService(i)
            } catch (e: Exception) {
                AppLog.log("Arka plan servisi başlatılamadı: ${e.message}. Uygulamayı açıp tekrar dene.")
            }
        }
    }
}
