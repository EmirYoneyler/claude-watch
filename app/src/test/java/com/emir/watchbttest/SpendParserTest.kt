package com.emir.watchbttest

import com.emir.watchbttest.notifications.SpendParser
import com.emir.watchbttest.notifications.SpendReport
import com.emir.watchbttest.notifications.SpendStore
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Calendar

class SpendParserTest {
    private val garanti = "com.garanti.cepsubesi"

    @Test fun turkishNumberFormats() {
        assertEquals(123456L, SpendParser.parseAmountKurus("1.234,56"))
        assertEquals(24590L, SpendParser.parseAmountKurus("245,90"))
        assertEquals(24590L, SpendParser.parseAmountKurus("245.90"))
        assertEquals(24500L, SpendParser.parseAmountKurus("245"))
        assertEquals(123400L, SpendParser.parseAmountKurus("1.234"))
        assertEquals(123456789L, SpendParser.parseAmountKurus("1.234.567,89"))
        assertEquals(24590L, SpendParser.parseAmountKurus("245,9"))
        assertNull(SpendParser.parseAmountKurus("abc"))
        assertNull(SpendParser.parseAmountKurus(""))
    }

    @Test fun formatsTl() {
        assertEquals("1.234,56", SpendParser.formatTl(123456))
        assertEquals("1.840", SpendParser.formatTl(184000))
        assertEquals("5,05", SpendParser.formatTl(505))
    }

    @Test fun parsesAmountAndMerchantFromSpendNotification() {
        val s = SpendParser.parse(garanti, "Kart Harcaması", "Kartınızdan 1.234,56 TL tutarında harcama MIGROS işyerinde yapıldı.", 1000L)!!
        assertEquals(123456L, s.kurus)
        assertEquals("MIGROS", s.merchant)
        assertEquals("yemek", s.category)
        assertEquals("Garanti BBVA", s.bank)
    }

    @Test fun parsesCurrencySymbolBeforeAmount() {
        val s = SpendParser.parse(garanti, "Harcama", "₺245,90 harcama: NETFLIX.COM'da", 1L)!!
        assertEquals(24590L, s.kurus)
        assertEquals("abonelik", s.category)
    }

    @Test fun parsesWithdrawnWording() {
        val s = SpendParser.parse(garanti, "", "Hesabınızdan 89,90 TL çekildi. Spotify", 1L)
        // "hesabınızdan ... çekildi" harcama sözcüğü içerir; tutar doğru olmalı
        assertEquals(8990L, s!!.kurus)
    }

    @Test fun ignoresIncomeBalanceAndOtherPackages() {
        assertNull(SpendParser.parse(garanti, "", "Hesabınıza 5.000,00 TL yatırıldı.", 1L))
        assertNull(SpendParser.parse(garanti, "", "Kart harcama limitiniz 20.000 TL", 1L))
        assertNull(SpendParser.parse(garanti, "", "İade: 100 TL harcama iadesi yapıldı", 1L))
        assertNull(SpendParser.parse(garanti, "", "Doğrulama kodunuz 123456", 1L))
        assertNull(SpendParser.parse("com.whatsapp", "", "245,90 TL harcama", 1L))
    }

    @Test fun unknownMerchantFallsBack() {
        val s = SpendParser.parse(garanti, "", "245,90 TL harcama yapıldı.", 1L)!!
        assertEquals("bilinmeyen işyeri", s.merchant)
        assertEquals("diğer", s.category)
    }

    private fun store() = SpendStore(File(Files.createTempDirectory("spendtest").toFile(), "spend.json"))
    private fun spend(k: Long, m: String, t: Long) = SpendParser.Spend(k, m, SpendParser.categoryOf(m), t, "Test")
    private fun ts(y: Int, mo: Int, d: Int) = Calendar.getInstance(SpendReport.ISTANBUL).apply { clear(); set(y, mo - 1, d, 12, 0) }.timeInMillis

    @Test fun storeDedupesPersistsAndClears() {
        val st = store()
        assertTrue(st.add(spend(1000, "A", 10_000)))
        assertFalse(st.add(spend(1000, "A", 20_000)))
        assertEquals(1, st.all().size)
        val file = File(Files.createTempDirectory("spendtest2").toFile(), "spend.json")
        val a = SpendStore(file); a.add(spend(500, "B", 1_000))
        assertEquals(1, SpendStore(file).all().size)
        // ham metin dosyada yok: yalnızca k, m, c, t, b
        assertFalse(file.readText().contains("harcama"))
        a.clear()
        assertTrue(SpendStore(file).all().isEmpty())
    }

    @Test fun summaryByPeriodAndCategory() {
        val st = store()
        val now = ts(2026, 11, 25) // Çarşamba
        st.add(spend(10000, "Migros", ts(2026, 11, 24)))
        st.add(spend(5000, "Starbucks", ts(2026, 11, 23))) // Pazartesi
        st.add(spend(7000, "Uber", ts(2026, 11, 22)))       // Pazar: önceki hafta
        st.add(spend(9900, "Netflix", ts(2026, 10, 5)))
        val (wf, wt) = SpendReport.range(SpendReport.Period.WEEK, now)
        val w = SpendReport.summarize(st.all(), wf, wt)
        assertEquals(15000L, w.totalKurus)
        assertEquals("yemek", w.byCategory.first().first)
        val (mf, mt) = SpendReport.range(SpendReport.Period.MONTH, now)
        assertEquals(22000L, SpendReport.summarize(st.all(), mf, mt).totalKurus)
        val (lf, lt) = SpendReport.range(SpendReport.Period.LAST_MONTH, now)
        assertEquals(9900L, SpendReport.summarize(st.all(), lf, lt).totalKurus)
        assertEquals(9900L, SpendReport.summarize(st.all(), lf, lt, merchant = "netflix").totalKurus)
        assertEquals(0L, SpendReport.summarize(st.all(), lf, lt, category = "yemek").totalKurus)
    }

    @Test fun detectsMonthlySubscriptions() {
        val st = store()
        st.add(spend(9900, "NETFLIX.COM", ts(2026, 9, 5)))
        st.add(spend(9900, "NETFLIX.COM", ts(2026, 10, 5)))
        st.add(spend(9900, "NETFLIX.COM", ts(2026, 11, 5)))
        st.add(spend(4000, "Migros", ts(2026, 11, 6)))
        st.add(spend(15000, "Migros", ts(2026, 11, 7))) // aynı ay, tutar farklı: abonelik değil
        val subs = SpendReport.subscriptions(st.all())
        assertEquals(1, subs.size)
        assertEquals("NETFLIX.COM", subs[0].merchant)
        assertEquals(3, subs[0].months)
    }
}
