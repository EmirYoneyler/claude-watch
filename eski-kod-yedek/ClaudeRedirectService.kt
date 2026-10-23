package com.emir.watchbttest

import android.content.ComponentName
import android.net.Uri
import android.os.Build
import android.telecom.CallRedirectionService
import android.telecom.PhoneAccountHandle
import androidx.annotation.RequiresApi

/**
 * Telefondan (veya saatten) yapılan her giden aramada çağrılır.
 * Aranan numara Claude'un numarasıysa arama operatöre gitmez,
 * bizim sahte arama hesabımıza yönlendirilir. Diğer aramalara dokunmaz.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class ClaudeRedirectService : CallRedirectionService() {

    override fun onPlaceCall(
        handle: Uri,
        initialPhoneAccount: PhoneAccountHandle,
        allowInteractiveResponse: Boolean
    ) {
        val digits = handle.schemeSpecificPart.orEmpty().filter { it.isDigit() }
        Bus.log("Yönlendirme servisi çağrıldı, numara: $digits")
        if (digits == CLAUDE_NUMBER) {
            Bus.log("Claude numarası arandı → uygulamaya yönlendiriliyor")
            ClaudeVoice.init(this)
            ClaudeVoice.armed = true
            val target = PhoneAccountHandle(
                ComponentName(this, FakeCallService::class.java), "claude"
            )
            redirectCall(handle, target, false)
        } else {
            placeCallUnmodified()
        }
    }

    companion object {
        /** Rehberde "Claude" kişisine kaydedilecek numara. */
        const val CLAUDE_NUMBER = "0000000"
    }
}