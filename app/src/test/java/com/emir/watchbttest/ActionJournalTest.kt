package com.emir.watchbttest

import com.emir.watchbttest.tools.ActionJournal
import com.emir.watchbttest.tools.AssistantTool
import com.emir.watchbttest.tools.ToolRegistry
import com.emir.watchbttest.tools.UndoLastTool
import com.emir.watchbttest.tools.UndoResult
import com.emir.watchbttest.tools.Undoer
import com.emir.watchbttest.tools.ChangesTodayTool
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ActionJournalTest {
    private val file = File(Files.createTempDirectory("journaltest").toFile(), "j.json")
    private var now = 1_000_000_000_000L
    private val journal = ActionJournal(file) { now }

    /** Geri almayı sayan sahte araç. */
    private class Fake(override val name: String, private val result: UndoResult) : AssistantTool {
        var undone = 0
        override val description = "x"
        override val inputSchema = JSONObject()
        override fun run(input: JSONObject) = "ok"
        override fun undo(entry: ActionJournal.Entry): UndoResult { undone++; return result }
    }

    @Test fun recordsSurviveRestartAndKeepOrder() {
        journal.record("a", "bir", JSONObject().put("k", 1))
        journal.record("b", "iki", JSONObject())
        val again = ActionJournal(file) { now }.entries()
        assertEquals(listOf("bir", "iki"), again.map { it.summary })
        assertEquals(1, again[0].data.getInt("k"))
        assertEquals("b", ActionJournal(file) { now }.lastPending()!!.tool)
    }

    @Test fun oldEntriesAreDroppedAfterSevenDays() {
        journal.record("a", "eski", JSONObject())
        now += ActionJournal.KEEP_MS - 1000
        journal.record("a", "yeni", JSONObject())
        assertEquals(2, journal.entries().size)
        now += 2000
        assertEquals(listOf("yeni"), journal.entries().map { it.summary })
    }

    @Test fun purgeRemovesOnlyMatchingToolEntries() {
        journal.record("memory", "x", JSONObject().put("t", "gizli"))
        journal.record("memory", "y", JSONObject().put("t", "baska"))
        journal.record("add_event", "z", JSONObject().put("t", "gizli"))
        assertEquals(1, journal.purge("memory") { it.data.toString().contains("gizli") })
        assertEquals(listOf("y", "z"), journal.entries().map { it.summary })
        assertEquals(1, journal.purge("memory"))
        assertEquals(listOf("z"), journal.entries().map { it.summary })
    }

    @Test fun undoMarksDoneAndSkipsToPreviousEntryNextTime() {
        val tool = Fake("t", UndoResult(true, "tamam"))
        val reg = ToolRegistry(listOf(tool), 0)
        journal.record("t", "birinci", JSONObject())
        journal.record("t", "ikinci", JSONObject())
        val undo = UndoLastTool({ journal }, { reg })
        assertTrue(undo.run(JSONObject()).startsWith("Geri alındı: ikinci"))
        assertEquals("birinci", journal.lastPending()!!.summary)
        assertTrue(undo.run(JSONObject()).startsWith("Geri alındı: birinci"))
        assertEquals("Geri alınacak bir değişiklik yok.", undo.run(JSONObject()))
        assertEquals(2, tool.undone)
    }

    @Test fun finalFailureBlocksEntryButTransientFailureDoesNot() {
        val final = Fake("final", UndoResult(false, "iş başladı"))
        val flaky = Fake("flaky", UndoResult(false, "ağ yok", retry = true))
        val reg = ToolRegistry(listOf(final, flaky), 0)
        val a = journal.record("final", "kalıcı", JSONObject())
        val b = journal.record("flaky", "geçici", JSONObject())
        assertFalse(Undoer.undo(journal, reg, b).done)
        assertTrue(journal.find(b.id)!!.pending) // tekrar denenebilir
        assertFalse(Undoer.undo(journal, reg, a).done)
        assertTrue(journal.find(a.id)!!.blocked)
        assertFalse(Undoer.undo(journal, reg, journal.find(a.id)!!).done)
        assertEquals(1, final.undone) // engellenen kayıt araca bir daha sorulmaz
    }

    @Test fun unknownToolAndDefaultUndoAreSafe() {
        val e = journal.record("yok", "x", JSONObject())
        assertFalse(Undoer.undo(journal, ToolRegistry(emptyList(), 0), e).done)
        val readOnly = object : AssistantTool {
            override val name = "ro"; override val description = "x"; override val inputSchema = JSONObject()
            override fun run(input: JSONObject) = "ok"
        }
        assertFalse(readOnly.undo(e).done)
    }

    @Test fun changesTodayListsOnlyToday() {
        now = Undoer.startOfToday(now) + 3_600_000L
        journal.record("a", "bugünkü iş", JSONObject())
        val tool = ChangesTodayTool({ journal }, { now })
        assertTrue(tool.run(JSONObject()).contains("bugünkü iş"))
        now += 2L * 86_400_000L
        assertTrue(tool.run(JSONObject()).contains("hiçbir değişiklik yapmadı"))
        assertTrue(tool.run(JSONObject().put("all_week", true)).contains("bugünkü iş"))
    }
}
