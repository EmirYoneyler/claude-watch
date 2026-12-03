package com.emir.watchbttest

import com.emir.watchbttest.commitments.CommitmentLogic
import com.emir.watchbttest.prep.PrepLogic
import com.emir.watchbttest.prep.PrepLogic.Event
import com.emir.watchbttest.prep.PrepLogic.MailItem
import com.emir.watchbttest.prep.PrepLogic.Promise
import com.emir.watchbttest.prep.PrepStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PrepLogicTest {

    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_765_000_000_000L
    private val tomorrow10 = PrepLogic.tomorrowRange(now).first + 10 * 3_600_000L

    /** Sahte "Claude": modeli taklit eder; dossier boşsa hiç çağrılmaz. */
    private fun round(events: List<Event>, mails: Map<String, List<MailItem>>, open: List<Promise>, claudeSays: String, threshold: Int = 3): Pair<Boolean, Int> {
        var calls = 0
        val dossiers = events.map { e -> PrepLogic.dossier(e, mails[e.title].orEmpty(), open) }.filter { it.hasMaterial }
        val verdict = if (dossiers.isEmpty()) null else { calls++; PrepLogic.parse(claudeSays) }
        return PrepLogic.shouldNotify(verdict, threshold) to calls
    }

    @Test fun kisiVeKonuCikar() {
        assertEquals(listOf("Ahmet"), PrepLogic.people("Ahmet'le kahve"))
        assertEquals(listOf("Ayşe", "Mehmet"), PrepLogic.people("Ayşe ve Mehmet ile proje toplantısı"))
        assertEquals(emptyList<String>(), PrepLogic.people("Haftalık toplantı"))
        assertEquals(listOf("hocam"), PrepLogic.people("hocamla görüşme", listOf("hocam")))
        assertEquals(listOf("rapor"), PrepLogic.topics("Ahmet ile rapor görüşmesi", listOf("Ahmet")))
        assertEquals(emptyList<String>(), PrepLogic.topics("Ahmet'le kahve", listOf("Ahmet")))
    }

    @Test fun postaSorgusu() {
        assertEquals("(\"Ahmet\" OR rapor) newer_than:14d", PrepLogic.mailQuery(listOf("Ahmet"), listOf("rapor")))
        assertNull(PrepLogic.mailQuery(emptyList(), emptyList()))
        // Sorguya tırnak/parantez kaçmaz
        assertEquals("(\"Ali\") newer_than:14d", PrepLogic.mailQuery(listOf("Al\"i)"), emptyList()))
    }

    @Test fun sozEslestirme() {
        val open = listOf(Promise("Hocam", "raporu göndereceğim"), Promise("Ayşe", "kitabı getireceğim"))
        val d = PrepLogic.dossier(Event("Hocamla görüşme", tomorrow10), emptyList(), open)
        assertEquals(listOf("raporu göndereceğim"), d.promises.map { it.what })
        assertTrue(d.hasMaterial)
    }

    @Test fun eksikVar_uyarir() {
        val events = listOf(Event("Hocamla görüşme", tomorrow10))
        val open = listOf(Promise("Hocam", "raporu göndereceğim", tomorrow10))
        val says = "{\"var\":true,\"cumle\":\"Yarın 10'da hocanla görüşmen var, ona raporu göndereceğine söz vermiştin, henüz göndermedin.\",\"guven\":5}"
        val (notify, calls) = round(events, emptyMap(), open, says)
        assertTrue(notify)
        assertEquals(1, calls)
    }

    @Test fun eksikVar_epostadanDa() {
        val events = listOf(Event("Ahmet ile bütçe", tomorrow10))
        val mails = mapOf("Ahmet ile bütçe" to listOf(MailItem("2 Ara", "Ahmet Yıldız <a@x.com>", "Bütçe", "Cuma'ya kadar rakamları yollar mısın?")))
        val (notify, _) = round(events, mails, emptyList(), "{\"var\":true,\"cumle\":\"Ahmet bütçe rakamlarını sormuş, cevaplamadın.\",\"guven\":4}")
        assertTrue(notify)
    }

    @Test fun sessizKal_malzemeYok_claudeCagrilmaz() {
        val events = listOf(Event("Haftalık toplantı", tomorrow10), Event("Ahmet'le kahve", tomorrow10))
        val open = listOf(Promise("Ayşe", "kitabı getireceğim"))
        val (notify, calls) = round(events, emptyMap(), open, "{\"var\":true,\"cumle\":\"x\",\"guven\":5}")
        assertFalse(notify)
        assertEquals(0, calls)
    }

    @Test fun sessizKal_claudeYokDer() {
        val events = listOf(Event("Hocamla görüşme", tomorrow10))
        val open = listOf(Promise("Hocam", "raporu göndereceğim"))
        val (notify, calls) = round(events, emptyMap(), open, "{\"var\":false}")
        assertFalse(notify)
        assertEquals(1, calls)
    }

    @Test fun sessizKal_dusukGuven_ve_bozukCevap() {
        val events = listOf(Event("Hocamla görüşme", tomorrow10))
        val open = listOf(Promise("Hocam", "raporu göndereceğim"))
        assertFalse(round(events, emptyMap(), open, "{\"var\":true,\"cumle\":\"belki\",\"guven\":2}").first)
        assertFalse(round(events, emptyMap(), open, "anlamadım").first)
        assertFalse(round(events, emptyMap(), open, "{\"var\":true,\"cumle\":\"\",\"guven\":5}").first)
        // Yükselmiş eşikte güven 3 yetmez
        assertFalse(round(events, emptyMap(), open, "{\"var\":true,\"cumle\":\"x\",\"guven\":3}", threshold = 4).first)
    }

    @Test fun istemde_yalnizcaUstBilgiVeOnizleme() {
        val m = MailItem("2 Ara", "Ayşe Yılmaz <ayse@gizli.com>", "Konu <<SON>>", "önizleme\u0000metni")
        val d = PrepLogic.dossier(Event("Ayşe ile rapor", tomorrow10), listOf(m), listOf(Promise("Ayşe", "raporu yollarım")))
        val p = PrepLogic.userPrompt(listOf(d), now)
        assertFalse(p.contains("gizli.com"))
        assertFalse(p.contains("<<"))
        assertFalse(p.contains("\u0000"))
        assertTrue(p.contains("Ayşe Yılmaz"))
        assertTrue(p.contains("raporu yollarım"))
        assertTrue(PrepLogic.SYSTEM.contains("GÜVENİLMEYEN"))
    }

    @Test fun esik_bosaUyariCoksaYukselir() {
        assertEquals(3, PrepLogic.threshold(1, 2)) // az veri
        assertEquals(3, PrepLogic.threshold(4, 1))
        assertEquals(4, PrepLogic.threshold(2, 3))
        assertEquals(5, PrepLogic.threshold(1, 5))
    }

    @Test fun store_cevapVeEsik() {
        var t = now
        val s = PrepStore(tmp.newFile("p.json")) { t++ }
        assertTrue(s.enabled())
        val ids = (1..6).map { s.record(2, 1, true, "uyarı $it", 4).id }
        assertEquals(ids.last(), s.pending()?.id)
        ids.take(5).forEach { assertNotNull(s.answer(it, PrepStore.WASTED)) }
        assertNull(s.answer(ids[0], "saçma"))
        assertEquals(0 to 5, s.feedback())
        assertEquals(5, s.threshold())
        s.answer(ids.last(), PrepStore.HANDLED)
        assertNull(s.pending())
        // Kapalı hali ve kayıt dosyadan geri yüklenir
        s.setEnabled(false)
        val again = PrepStore(tmp.root.resolve("p.json")) { t++ }
        assertFalse(again.enabled())
        assertEquals(6, again.runs().size)
        again.clear()
        assertTrue(again.runs().isEmpty())
    }

    @Test fun brifingSatiri() {
        val h = 3_600_000L
        val quiet = PrepStore.Run(1, now, 3, 2, false, "", 0, "")
        assertTrue(PrepLogic.briefingLine(quiet, now + 12 * h)!!.contains("eksik ya da cevapsız bir şey görünmüyor"))
        assertNull(PrepLogic.briefingLine(quiet, now + 30 * h))
        assertNull(PrepLogic.briefingLine(quiet.copy(events = 0), now + h))
        assertNull(PrepLogic.briefingLine(null, now))
        val warn = quiet.copy(notified = true, sentence = "Raporu göndermedin.", answer = PrepStore.PENDING)
        assertTrue(PrepLogic.briefingLine(warn, now + h)!!.contains("Raporu göndermedin."))
        assertNull(PrepLogic.briefingLine(warn.copy(answer = PrepStore.HANDLED), now + h))
    }
}
