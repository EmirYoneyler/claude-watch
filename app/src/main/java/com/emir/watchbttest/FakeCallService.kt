package com.emir.watchbttest

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.telecom.CallAudioState
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager

/**
 * Sistem tarafından yönetilen arama hesabı. Android bu aramaları gerçek arama gibi
 * gösterir ve Bluetooth cihazlara (saat) bildirir; böylece saatin mikrofonu ve
 * hoparlörü bize açılır.
 */
class FakeCallService : ConnectionService() {

    override fun onCreate() {
        super.onCreate()
        VoiceSession.init(this)
        CallLog.init(this)
    }

    /** "Claude'u ara" butonu veya saatteki Konuş butonu: Claude arıyor. */
    override fun onCreateIncomingConnection(
        account: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val c = ClaudeConnection()
        c.setAddress(Uri.fromParts("tel", Config.CLAUDE_NUMBER, null), TelecomManager.PRESENTATION_ALLOWED)
        c.setRinging()
        current = c
        AppLog.log("Claude arıyor, saatten cevapla.")
        return c
    }

    /** Saatten "Claude" kişisi arandı (yönlendirilmiş giden arama). */
    override fun onCreateOutgoingConnection(
        account: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val digits = request?.address?.schemeSpecificPart.orEmpty().filter { it.isDigit() }
        if (digits.isNotEmpty() && digits != Config.CLAUDE_NUMBER) {
            // Bir arkadaşın numarası Claude hesabıyla aranmış: Claude açmasın, arama düşsün ve nasıl düzeltileceği söylensin
            AppLog.log("Normal bir numara Claude hesabıyla arandı; arama durduruldu.")
            Notifier.showIdea(this, "📞 Arama Claude hesabıyla başlatıldı",
                "Normal aramalar için Telefon → Ayarlar → Arama hesapları → varsayılanı Türk Telekom ya da 'Her seferinde sor' yap. Sonra tekrar ara.")
            return Connection.createFailedConnection(android.telecom.DisconnectCause(android.telecom.DisconnectCause.ERROR))
        }
        val c = ClaudeConnection()
        c.setAddress(request?.address, TelecomManager.PRESENTATION_ALLOWED)
        c.setDialing()
        current = c
        VoiceSession.armed = true
        AppLog.log("Claude aranıyor...")
        // Kısa bir "çalıyor" süresinden sonra karşı taraf açmış gibi yap
        Handler(Looper.getMainLooper()).postDelayed({ if (current === c) c.onAnswer() }, 800)
        return c
    }

    override fun onCreateIncomingConnectionFailed(account: PhoneAccountHandle?, request: ConnectionRequest?) {
        AppLog.log("Gelen arama oluşturulamadı (arama hesabı kapalı olabilir).")
    }

    override fun onCreateOutgoingConnectionFailed(account: PhoneAccountHandle?, request: ConnectionRequest?) {
        AppLog.log("Giden arama oluşturulamadı (arama hesabı kapalı olabilir).")
    }

    companion object {
        @Volatile
        var current: ClaudeConnection? = null
    }
}

class ClaudeConnection : Connection() {

    init {
        setCallerDisplayName("Claude", TelecomManager.PRESENTATION_ALLOWED)
        connectionCapabilities = CAPABILITY_MUTE
        // Önemli: internet araması gibi işle. Ses modeme değil uygulamaya gelir
        // (MODE_IN_COMMUNICATION), saat ise yine "arama var" diye görür.
        audioModeIsVoip = true
        setInitializing()
    }

    override fun onAnswer() {
        CallLog.finish("answered")
        setActive()
        // Bluetooth (saat/araba) varsa ona ver; yoksa telefonun kendisinde kalsın (seçimi VoiceSession yapar)
        @Suppress("DEPRECATION")
        if (callAudioState?.supportedRouteMask?.and(CallAudioState.ROUTE_BLUETOOTH) != 0) setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
        AppLog.log("Arama açıldı.")
        if (VoiceSession.armed) VoiceSession.start()
    }

    override fun onReject() {
        CallLog.finish("rejected")
        end(DisconnectCause.REJECTED, "Arama reddedildi.")
    }

    override fun onDisconnect() = end(DisconnectCause.LOCAL, "Arama kapatıldı.")

    override fun onAbort() = end(DisconnectCause.CANCELED, "Arama iptal edildi.")

    fun hangUp() = onDisconnect()

    /** Çalıp açılmayan aramayı cevapsız olarak kapatır. */
    fun missed() {
        if (state == STATE_RINGING) {
            VoiceSession.armed = false
            CallLog.finish("missed")
            end(DisconnectCause.MISSED, "Arama cevapsız kaldı.")
        }
    }

    @Deprecated("API 34'te eskidi ama hâlâ çalışıyor")
    override fun onCallAudioStateChanged(state: CallAudioState) {
        AppLog.log(
            "Ses yolu: ${CallAudioState.audioRouteToString(state.route)}" +
                (state.activeBluetoothDevice?.let { " (${it.name})" } ?: "")
        )
    }

    private fun end(cause: Int, message: String) {
        VoiceSession.stop()
        setDisconnected(DisconnectCause(cause))
        destroy()
        VoiceSession.releaseAudio()
        if (FakeCallService.current === this) FakeCallService.current = null
        AppLog.log(message)
    }
}
