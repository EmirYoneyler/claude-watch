package com.emir.watchbttest

import com.emir.watchbttest.usage.FeatureLog
import com.emir.watchbttest.usage.FeatureReport
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FeatureReportTest {
    private val day = 24L * 60 * 60 * 1000

    private fun fresh() {
        val dir = createTempDir("featurereport")
        FeatureLog.init(File(dir, "log.tsv"), File(dir, "tools.txt"))
    }

    @Test fun reportHasOnlyNamesAndCounts() {
        fresh()
        val now = System.currentTimeMillis()
        FeatureLog.setKnownTools(listOf("get_weather", "set_timer", "dead_tool"))
        FeatureLog.record("get_weather", true, FeatureLog.VOICE, now - day)
        FeatureLog.record("get_weather", false, FeatureLog.TEXT, now - 2 * day)
        FeatureLog.record("set_timer", true, FeatureLog.VOICE, now - 3 * day)
        val r = FeatureReport.build(7, now)
        assertEquals(3, r.getInt("total_calls"))
        assertEquals(2, r.getInt("voice_calls"))
        assertEquals(1, r.getInt("text_calls"))
        assertEquals(2, r.getJSONObject("tools").getJSONObject("get_weather").getInt("calls"))
        assertEquals(1, r.getJSONObject("tools").getJSONObject("get_weather").getInt("errors"))
        assertEquals("[\"dead_tool\"]", r.getJSONArray("unused").toString())
        assertEquals("get_weather", r.getJSONArray("top").getString(0))
        assertEquals(3, r.getInt("data_days"))
    }

    @Test fun mergeKeepsHistoryAndReplacesSameDay() {
        fresh()
        val now = System.currentTimeMillis()
        FeatureLog.record("a", true, FeatureLog.VOICE, now)
        val w1 = FeatureReport.build(7, now - 7 * day)
        val w2 = FeatureReport.build(7, now)
        val m1 = FeatureReport.merge(null, w1)
        val m2 = FeatureReport.merge(m1, w2)
        assertEquals(2, m2.getJSONArray("history").length())
        val m3 = FeatureReport.merge(m2, w2)
        assertEquals(2, m3.getJSONArray("history").length())
        assertEquals(w2.getString("generated_at"), m3.getJSONObject("latest").getString("generated_at"))
    }
}
