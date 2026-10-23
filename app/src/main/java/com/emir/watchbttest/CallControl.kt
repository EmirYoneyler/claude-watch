package com.emir.watchbttest

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager

/**
 * "Claude" arama hesabı: saatin ses kanalını açmak için sahte telefon görüşmesi.
 * Android bu aramayı gerçek arama sanar ve saate iletir.
 */
object CallControl {

    fun handle(context: Context) = PhoneAccountHandle(
        ComponentName(context, FakeCallService::class.java), Config.PHONE_ACCOUNT_ID
    )

    private fun telecom(context: Context) =
        context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager

    /** Arama hesabını sisteme kaydeder (bir kez yeterli). */
    fun registerAccount(context: Context) {
        val account = PhoneAccount.builder(handle(context), "Claude")
            .setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER)
            .setSupportedUriSchemes(listOf(PhoneAccount.SCHEME_TEL))
            .build()
        telecom(context).registerPhoneAccount(account)
        AppLog.log("Arama hesabı kaydedildi.")
    }

    /** Hesap açık mı? (null = öğrenilemedi) */
    fun isAccountEnabled(context: Context): Boolean? = try {
        telecom(context).getPhoneAccount(handle(context))?.isEnabled
    } catch (e: Exception) {
        null
    }

    /** Arama hesapları ayar ekranını açar (hesabı elle açmak için). */
    fun openAccountSettings(context: Context) {
        try {
            context.startActivity(
                Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            AppLog.log("Ayar ekranı açılamadı. Ayarlar'da 'Arama hesapları'nı ara.")
        }
    }

    /** Claude'dan gelen bir arama başlatır; saat çalar, cevaplayınca sohbet başlar. */
    fun startClaudeCall(context: Context): Boolean {
        if (VoiceSession.active) {
            AppLog.log("Görüşme zaten sürüyor.")
            return false
        }
        VoiceSession.armed = true
        return try {
            telecom(context).addNewIncomingCall(handle(context), Bundle())
            AppLog.log("Claude araması başlatıldı.")
            true
        } catch (e: Exception) {
            VoiceSession.armed = false
            AppLog.log("Arama başlatılamadı: ${e.message}. Arama hesabı açık mı?")
            false
        }
    }

    /** Süren Claude görüşmesini kapatır. */
    fun hangUp() {
        FakeCallService.current?.hangUp()
    }
}
