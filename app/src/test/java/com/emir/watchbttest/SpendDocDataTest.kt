package com.emir.watchbttest

import com.emir.watchbttest.notifications.SpendReport
import com.emir.watchbttest.notifications.SpendStore
import com.emir.watchbttest.tools.SpendDocData
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class SpendDocDataTest {
    private fun t(y: Int, m: Int, d: Int) = Calendar.getInstance(SpendReport.ISTANBUL).apply { clear(); set(y, m, d, 12, 0) }.timeInMillis

    @Test
    fun buildsTotalsInKotlinAndSkipsOtherMonths() {
        val now = t(2026, Calendar.NOVEMBER, 20)
        val list = listOf(
            SpendStore.Entry(12_550, "Migros", "yemek", t(2026, Calendar.NOVEMBER, 3), "Garanti"),
            SpendStore.Entry(5_000, "Netflix", "abonelik", t(2026, Calendar.NOVEMBER, 10), "Garanti"),
            SpendStore.Entry(7_450, "Migros", "yemek", t(2026, Calendar.NOVEMBER, 12), "Akbank"),
            SpendStore.Entry(99_900, "Eski", "diğer", t(2026, Calendar.OCTOBER, 30), "Akbank")
        )
        val j = SpendDocData.build(list, SpendReport.Period.MONTH, now)
        assertEquals("2026-11", j.getString("donem"))
        assertEquals(3, j.getInt("adet"))
        assertEquals(250.0, j.getDouble("toplam_tl"), 0.0001)
        assertEquals("yemek", j.getJSONArray("kategori_toplamlari").getJSONObject(0).getString("kategori"))
        assertEquals(200.0, j.getJSONArray("kategori_toplamlari").getJSONObject(0).getDouble("toplam_tl"), 0.0001)
        assertEquals("Migros", j.getJSONArray("harcamalar").getJSONObject(0).getString("isyeri"))
    }
}
