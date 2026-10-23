package com.emir.watchbttest

import android.net.Uri
import android.telecom.CallAudioState
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager

/** Ekrana log yazmak için basit köprü (MainActivity bağlar). */
object Bus {
    var sink: ((String) -> Unit)? = null
    fun log(msg: String) = sink?.invoke(msg)
}

/**
 * Sistem tarafından yönetilen (managed) sahte arama servisi.
 * Android bu aramayı gerçek arama gibi telefonun arama ekranında gösterir
 * ve Bluetooth cihazlara (saat) bildirir.
 */
class FakeCallService : ConnectionService() {

    override fun onCreate() {
        super.onCreate()
        // Uygulama ekranı kapalıyken de ses motoru hazır olsun
        ClaudeVoice.init(this)
    }

    /** Saatten "Claude" arandığında (yönlendirilmiş giden arama) */
    override fun onCreateOutgoingConnection(
        account: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val c = FakeConnection()
        c.setAddress(request?.address, TelecomManager.PRESENTATION_ALLOWED)
        c.setCallerDisplayName("Claude", TelecomManager.PRESENTATION_ALLOWED)
        c.connectionCapabilities = Connection.CAPABILITY_MUTE
        c.audioModeIsVoip = true
        c.setDialing()
        current = c
        Bus.log("Giden Claude araması kuruluyor...")
        // Kısa bir "çalıyor" süresinden sonra karşı taraf açmış gibi yap
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (current === c) c.onAnswer()
        }, 800)
        return c
    }

    override fun onCreateOutgoingConnectionFailed(
        account: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) {
        Bus.log("Giden Claude araması oluşturulamadı (hesap kapalı olabilir).")
    }

    override fun onCreateIncomingConnection(
        account: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val c = FakeConnection()
        c.setAddress(Uri.fromParts("tel", "Claude", null), TelecomManager.PRESENTATION_ALLOWED)
        c.setCallerDisplayName("Claude", TelecomManager.PRESENTATION_ALLOWED)
        c.connectionCapabilities = Connection.CAPABILITY_MUTE
        // Önemli: aramayı internet (VoIP) araması gibi işle.
        // Böylece ses modeme değil uygulamaya gelir (MODE_IN_COMMUNICATION),
        // saat ise yine "arama var" diye görür.
        c.audioModeIsVoip = true
        c.setInitializing()
        c.setRinging()
        current = c
        Bus.log("Sahte arama: ÇALIYOR. Saat titriyor mu? Saatten cevapla.")
        return c
    }

    override fun onCreateIncomingConnectionFailed(
        account: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) {
        Bus.log("Sistem gelen aramayı oluşturamadı (hesap kapalı olabilir).")
    }

    companion object {
        var current: FakeConnection? = null
    }
}

class FakeConnection : Connection() {

    override fun onAnswer() {
        setActive()
        Bus.log("Arama CEVAPLANDI.")
        if (ClaudeVoice.armed) ClaudeVoice.start()
        // Sesi Bluetooth'a (saate) yönlendirmeyi iste
        @Suppress("DEPRECATION")
        setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
    }

    override fun onReject() = end(DisconnectCause.REJECTED, "Arama reddedildi.")

    override fun onDisconnect() = end(DisconnectCause.LOCAL, "Arama bitirildi.")

    override fun onAbort() = end(DisconnectCause.CANCELED, "Arama iptal edildi.")

    @Deprecated("API 34'te eskidi ama hâlâ çalışıyor")
    override fun onCallAudioStateChanged(state: CallAudioState) {
        val routes = buildList {
            if (state.supportedRouteMask and CallAudioState.ROUTE_BLUETOOTH != 0) add("BLUETOOTH")
            if (state.supportedRouteMask and CallAudioState.ROUTE_EARPIECE != 0) add("AHİZE")
            if (state.supportedRouteMask and CallAudioState.ROUTE_SPEAKER != 0) add("HOPARLÖR")
            if (state.supportedRouteMask and CallAudioState.ROUTE_WIRED_HEADSET != 0) add("KABLOLU")
        }
        Bus.log(
            "Arama ses yolu: ${CallAudioState.audioRouteToString(state.route)} " +
                    "| desteklenen: $routes | BT cihaz: ${state.activeBluetoothDevice?.name ?: "-"}"
        )
    }

    private fun end(cause: Int, msg: String) {
        ClaudeVoice.stop()
        setDisconnected(DisconnectCause(cause))
        destroy()
        FakeCallService.current = null
        Bus.log(msg)
    }
}