package com.emir.watchbttest

import org.junit.Assert.assertEquals
import org.junit.Test

class KeysTest {

    @Test
    fun yapistirilanAnahtarTemizlenir() {
        assertEquals("sk-ant-abc_1-2", Keys.clean("  sk-ant-abc_1-2\n"))
        assertEquals("sk-ant-abc", Keys.clean("ANTHROPIC_API_KEY=\"sk-ant-abc\""))
        assertEquals("github_pat_AB=c", Keys.clean("GITHUB_TOKEN=github_pat_AB=c\r\n"))
        assertEquals("https://ntfy.sh", Keys.clean("https://ntfy.sh "))
        assertEquals("", Keys.clean(" \n"))
    }

    /** APK herkese açık yayınlanır; derlemeye gömülen her değer okunabilir. */
    @Test
    fun derlemeyeAnahtarGomulmez() {
        val secret = Regex("KEY|TOKEN|SECRET|PASSWORD|TOPIC")
        assertEquals(emptyList<String>(), BuildConfig::class.java.fields.map { it.name }.filter { secret.containsMatchIn(it) })
    }
}
