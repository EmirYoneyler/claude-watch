package com.emir.watchbttest

import android.net.Uri
import android.os.Build
import android.telecom.CallRedirectionService
import android.telecom.PhoneAccountHandle
import androidx.annotation.RequiresApi

/**
 * Telefondan veya saatten yapılan her giden aramada çağrılır.
 * Aranan numara Claude'un numarasıysa arama operatöre gitmez, bizim arama
 * hesabımıza yönlendirilir. Diğer aramalara dokunmaz.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class ClaudeRedirectService : CallRedirectionService() {

    override fun onPlaceCall(
        handle: Uri,
        initialPhoneAccount: PhoneAccountHandle,
        allowInteractiveResponse: Boolean
    ) {
        val digits = handle.schemeSpecificPart.orEmpty().filter { it.isDigit() }
        if (digits == Config.CLAUDE_NUMBER) {
            AppLog.log("Claude numarası arandı, uygulamaya yönlendiriliyor.")
            VoiceSession.init(this)
            VoiceSession.armed = true
            redirectCall(handle, CallControl.handle(this), false)
        } else if (initialPhoneAccount == CallControl.handle(this)) {
            // Rehberden normal bir arama "Claude" hesabıyla başlatılmış (varsayılan hesap yanlışlıkla Claude seçilmiş):
            // arama Claude'a değil SIM kartına gitsin
            val sim = try {
                val tm = getSystemService(android.telecom.TelecomManager::class.java)
                @Suppress("MissingPermission")
                tm.callCapablePhoneAccounts.firstOrNull { it != CallControl.handle(this) }
            } catch (e: Exception) { null }
            if (sim != null) {
                AppLog.log("Normal arama Claude hesabından SIM'e aktarıldı.")
                redirectCall(handle, sim, false)
            } else {
                AppLog.log("Normal arama Claude hesabıyla başlatıldı ve SIM bulunamadı; Telefon → Ayarlar → Arama hesapları'ndan varsayılanı SIM yap.")
                placeCallUnmodified()
            }
        } else {
            placeCallUnmodified()
        }
    }
}
