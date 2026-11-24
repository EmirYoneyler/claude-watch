package com.emir.watchbttest

import android.text.InputType
import com.emir.watchbttest.ime.KeyboardLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardLogicTest {

    @Test fun passwordFieldsAreDetected() {
        assertTrue(KeyboardLogic.isPasswordField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertTrue(KeyboardLogic.isPasswordField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(KeyboardLogic.isPasswordField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertTrue(KeyboardLogic.isPasswordField(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
        assertFalse(KeyboardLogic.isPasswordField(InputType.TYPE_CLASS_TEXT))
        assertFalse(KeyboardLogic.isPasswordField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
    }

    @Test fun spokenInstructions() {
        assertTrue(KeyboardLogic.looksLikeInstruction("Daha kısa yap"))
        assertTrue(KeyboardLogic.looksLikeInstruction("İngilizceye çevir."))
        assertFalse(KeyboardLogic.looksLikeInstruction("yarın saat üçte toplantıya geliyorum seni de bekliyorum"))
        assertFalse(KeyboardLogic.looksLikeInstruction(""))
    }

    @Test fun namesAreExtractedFromMemory() {
        val names = KeyboardLogic.extractNames(listOf("Emir Yöneyler Aselsan'da staj başvurusu yaptı.", "Hatırla: vize 12 Aralık'ta", "- Ahmet hoca ile görüştü"))
        assertTrue(names.any { it.startsWith("Emir Yöneyler") })
        assertTrue(names.any { it.startsWith("Aselsan") })
        assertTrue(names.any { it == "Aralık'ta" || it.startsWith("Aralık") })
        assertFalse(names.any { it.lowercase() == "hatırla" })
    }

    @Test fun promptsCarryNamesAndMode() {
        val s = KeyboardLogic.system(KeyboardLogic.Mode.ENGLISH, listOf("Aselsan"))
        assertTrue(s.contains("İngilizce") && s.contains("Aselsan"))
        assertFalse(KeyboardLogic.system(KeyboardLogic.Mode.CLEAN, emptyList()).contains("özel adları"))
        assertEquals("merhaba", KeyboardLogic.tidy("  \"merhaba\" "))
    }
}
