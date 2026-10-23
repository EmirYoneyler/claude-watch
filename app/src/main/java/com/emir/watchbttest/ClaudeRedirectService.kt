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
        } else {
            placeCallUnmodified()
        }
    }
}
