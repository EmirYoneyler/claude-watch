package com.emir.watchbttest

import com.emir.watchbttest.notifications.NotificationStore
import org.junit.Assert.*
import org.junit.Test

class NotificationStoreTest {
    @Test fun otpAndVerificationAreSensitive() {
        assertTrue(NotificationStore.isSensitive("Doğrulama kodunuz: 483920"))
        assertTrue(NotificationStore.isSensitive("Your verification code is 123456"))
        assertTrue(NotificationStore.isSensitive("Giriş", "Tek kullanımlık şifre 5521"))
        assertTrue(NotificationStore.isSensitive("Kodunuz 4821 kodu kimseyle paylaşmayın"))
    }

    @Test fun bankNotificationsAreSensitive() {
        assertTrue(NotificationStore.isSensitive("Ziraat", "Hesabınızdan 250,00 TL harcama yapıldı"))
        assertTrue(NotificationStore.isSensitive("Bakiyeniz 1.200 TL"))
        assertTrue(NotificationStore.isSensitive("EFT işleminiz gerçekleşti"))
    }

    @Test fun normalMessagesAreKept() {
        assertFalse(NotificationStore.isSensitive("Ayşe", "Akşam yemeğe geliyor musun?"))
        assertFalse(NotificationStore.isSensitive("Kargo", "Kargon yarın teslim edilecek"))
    }

    @Test fun defaultsToWhatsAppOnlyKnownApps() {
        assertEquals(setOf("com.whatsapp", "com.whatsapp.w4b"), NotificationStore.DEFAULT_ALLOWED)
        assertTrue(NotificationStore.KNOWN_APPS.keys.containsAll(NotificationStore.DEFAULT_ALLOWED))
        assertTrue("com.google.android.gm" in NotificationStore.KNOWN_APPS)
    }
}
