package com.emir.watchbttest

import com.emir.watchbttest.usage.FeatureLog
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FeatureLogTest {
    private val day = 24L * 60 * 60 * 1000

    private fun fresh(): Pair<File, File> {
        val dir = createTempDir("featurelog")
        val log = File(dir, "log.tsv")
        val tools = File(dir, "tools.txt")
        FeatureLog.init(log, tools)
        return log to tools
    }

    @Test fun countsOnlyLastSevenDays() {
        fresh()
        val now = System.currentTimeMillis()
        FeatureLog.record("get_weather", true, FeatureLog.VOICE, now - 1 * day)
        FeatureLog.record("get_weather", false, FeatureLog.TEXT, now - 2 * day)
        FeatureLog.record("set_timer", true, FeatureLog.VOICE, now - 9 * day)
        assertEquals(mapOf("get_weather" to 2), FeatureLog.counts(7, now))
        assertEquals(mapOf("get_weather" to 1), FeatureLog.errorCounts(7, now))
        assertEquals(mapOf("voice" to 1, "text" to 1), FeatureLog.channelCounts(7, now))
    }

    @Test fun neverCalledToolsShowWithZero() {
        fresh()
        FeatureLog.setKnownTools(listOf("a", "b", "c"))
        FeatureLog.record("b", true, FeatureLog.VOICE)
        FeatureLog.record("b", true, FeatureLog.VOICE)
        FeatureLog.record("c", true, FeatureLog.TEXT)
        assertEquals(listOf("b" to 2, "c" to 1, "a" to 0), FeatureLog.rows())
    }

    @Test fun persistsAndReloads() {
        val (log, tools) = fresh()
        FeatureLog.record("x", true, FeatureLog.TEXT)
        FeatureLog.init(log, tools)
        assertEquals(mapOf("x" to 1), FeatureLog.counts())
    }

    @Test fun oldEntriesArePrunedOnLoad() {
        val (log, tools) = fresh()
        FeatureLog.record("old", true, FeatureLog.VOICE, System.currentTimeMillis() - 30 * day)
        FeatureLog.record("new", true, FeatureLog.VOICE)
        FeatureLog.init(log, tools)
        assertEquals(mapOf("new" to 1), FeatureLog.counts(60))
    }

    @Test fun onlyNameAndFlagsAreStored() {
        val (log, _) = fresh()
        FeatureLog.record("tool\twith\ntabs", true, FeatureLog.TEXT, 1000L + System.currentTimeMillis())
        val lines = log.readLines()
        assertEquals(1, lines.size)
        assertEquals(4, lines[0].split('\t').size)
    }

    @Test fun corruptLinesAreIgnored() {
        val (log, tools) = fresh()
        log.writeText("garbage\n${System.currentTimeMillis()}\tok_tool\t1\tvoice\n")
        FeatureLog.init(log, tools)
        assertEquals(mapOf("ok_tool" to 1), FeatureLog.counts())
    }
}
