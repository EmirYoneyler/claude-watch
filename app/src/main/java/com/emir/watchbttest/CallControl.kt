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
    fun isAccountEnabled(context: Context): Boolean? {
        if (accountRefused) return false
        return try {
            telecom(context).getPhoneAccount(handle(context))?.isEnabled
        } catch (e: Exception) {
            null
        }
    }

    /** Android aramayı "hesap kapalı" diye reddetti (uygulama elle yeniden kurulunca oluyor). Başarılı aramada sıfırlanır. */
    @Volatile var accountRefused = false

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
    fun startClaudeCall(context: Context, reason: String? = null, kind: String = "manual"): Boolean {
        if (VoiceSession.active) {
            AppLog.log("Görüşme zaten sürüyor.")
            return false
        }
        VoiceSession.armed = true
        // Emir'in kendi bastığı arama dışında her aramanın konusu çalmadan önce kaydedilir
        if (reason != null) { CallLog.init(context); CallLog.ringing(reason, kind) }
        return try {
            telecom(context).addNewIncomingCall(handle(context), Bundle())
            accountRefused = false
            AppLog.log("Claude araması başlatıldı.")
            true
        } catch (e: Exception) {
            VoiceSession.armed = false
            if (reason != null) CallLog.finish("failed")
            if (e is SecurityException || e.message.orEmpty().contains("not enabled")) {
                // Hesap kapalı: yeniden kaydet ve açma ekranını kendiliğinden aç
                accountRefused = true
                try { registerAccount(context) } catch (x: Exception) { }
                AppLog.log("Arama hesabı kapalı. Açılan listede 'Claude'u aç (Xiaomi: Telefon → Ayarlar → Arama hesapları).")
                openAccountSettings(context)
            } else {
                AppLog.log("Arama başlatılamadı: ${e.message}")
            }
            false
        }
    }

    /** Süren Claude görüşmesini kapatır. */
    fun hangUp() {
        FakeCallService.current?.hangUp()
    }
}
