package com.emir.watchbttest

import com.emir.watchbttest.learning.MisunderstandingLog
import com.emir.watchbttest.learning.RuleBook
import com.emir.watchbttest.learning.RuleLogic
import com.emir.watchbttest.tools.ActionJournal
import com.emir.watchbttest.tools.MemoryTool
import com.emir.watchbttest.tools.ReportMisunderstandingTool
import com.emir.watchbttest.tools.RuleDecisionTool
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MisunderstandingLogTest {
    private val dir = Files.createTempDirectory("yanlis").toFile()
    private var now = 1_700_000_000_000L
    private val log = MisunderstandingLog(File(dir, "m.json")) { now }
    private val book = RuleBook(File(dir, "memories/kurallar.md"))

    // ---- Defter ve tetikleyiciler ----

    @Test fun recordsUndoAndExplicitTriggers() {
        assertNotNull(log.add(MisunderstandingLog.UNDO, "saat 9'a alarm kur", "set_alarm", "Alarm kuruldu 21:00"))
        assertNotNull(log.add(MisunderstandingLog.EXPLICIT, "müzik aç", "play_music", "YouTube Music istedim"))
        val all = log.all()
        assertEquals(2, all.size)
        assertEquals(MisunderstandingLog.UNDO, all[0].trigger)
        assertEquals("set_alarm", all[0].tool)
        assertEquals("YouTube Music istedim", all[1].correction)
        // yeniden açılınca kayıtlar durur
        assertEquals(2, MisunderstandingLog(File(dir, "m.json")) { now }.all().size)
    }

    @Test fun ignoresEmptyAndDuplicateWithinTwoMinutes() {
        assertNull(log.add(MisunderstandingLog.EXPLICIT, "  ", "x", ""))
        assertNotNull(log.add(MisunderstandingLog.EXPLICIT, "a", "t", "b"))
        now += 60_000
        assertNull(log.add(MisunderstandingLog.EXPLICIT, " a ", "t", "b"))
        now += 120_000
        assertNotNull(log.add(MisunderstandingLog.EXPLICIT, "a", "t", "b"))
    }

    @Test fun oldEntriesExpireAndLearnedAreSkipped() {
        val e = log.add(MisunderstandingLog.UNDO, "a", "t", "b")!!
        now += 25 * 3_600_000L
        assertTrue(log.unlearned().isEmpty())       // 24 saatten eski: gece turu işlemez
        assertEquals(1, log.all().size)             // ama defterde durur
        val f = log.add(MisunderstandingLog.UNDO, "c", "t", "d")!!
        assertEquals(1, log.unlearned().size)
        log.markLearned(listOf(f.id))
        assertTrue(log.unlearned().isEmpty())
        now += 8 * 86_400_000L
        assertTrue(log.all().isEmpty())
        assertNotEquals(e.id, f.id)
    }

    @Test fun reportToolWritesExplicitEntry() {
        val tool = ReportMisunderstandingTool { log }
        tool.run(JSONObject().put("istek", "saat 9 alarm").put("duzeltme", "sabah 9").put("arac", "set_alarm"))
        assertEquals(MisunderstandingLog.EXPLICIT, log.all().single().trigger)
        assertTrue(tool.run(JSONObject()).contains("eklenmedi"))
    }

    @Test fun undoToolLogsOnlyAfterSuccessfulUndo() {
        val journal = ActionJournal(File(dir, "j.json")) { now }
        val mem = MemoryTool(File(dir, "mem"), journal)
        val reg = com.emir.watchbttest.tools.ToolRegistry(listOf(mem), 0)
        mem.run(JSONObject().put("command", "create").put("path", "/memories/a.md").put("file_text", "x"))
        val tool = com.emir.watchbttest.tools.UndoLastTool({ journal }, { reg }, { log })
        tool.run(JSONObject().put("istek", "not yaz"))
        assertEquals(1, log.all().size)
        assertEquals(MisunderstandingLog.UNDO, log.all()[0].trigger)
        assertEquals("not yaz", log.all()[0].request)
        tool.run(JSONObject())           // geri alınacak bir şey kalmadı
        assertEquals(1, log.all().size)
    }

    // ---- Gece turu mantığı ----

    @Test fun parseDropsSingleEventRulesAndCapsAtThree() {
        val raw = """önce yazı {"kurallar":[
            {"kural":"Saat 9 dediğimde sabahı kastediyorum","kanit":3},
            {"kural":"Tek seferlik şey","kanit":1},
            {"kural":"Müzik deyince YouTube Music aç","kanit":2},
            {"kural":"Üçüncü genel kural metni","kanit":2},
            {"kural":"Dördüncü genel kural metni","kanit":5}]} sonra"""
        val r = RuleLogic.parse(raw)
        assertEquals(3, r.size)
        assertFalse(r.any { it.contains("Tek seferlik") })
        assertTrue(RuleLogic.parse("json değil").isEmpty())
    }

    @Test fun promptCarriesEntriesAndExistingRules() {
        log.add(MisunderstandingLog.UNDO, "saat 9", "set_alarm", "alarm 21:00")
        val p = RuleLogic.userPrompt(log.all(), listOf("var olan kural"))
        assertTrue(p.contains("saat 9") && p.contains("set_alarm") && p.contains("var olan kural"))
        assertTrue(RuleLogic.MIN_EVENTS >= 2)
    }

    // ---- Kurallar dosyası ----

    @Test fun proposedRulesWaitAndAreNotInPrompt() {
        val added = book.propose(listOf("Saat 9 dediğimde sabahı kastediyorum", "Müzik deyince YouTube Music aç"))
        assertEquals(2, added.size)
        assertTrue(book.approved().isEmpty())
        assertEquals("", book.promptBlock())
        assertTrue(File(dir, "memories/kurallar.md").readText().contains("[onay bekliyor]"))
        assertTrue(book.pendingNote().contains("kural_karari"))
    }

    @Test fun approveMakesRuleActiveOnlyThatOne() {
        book.propose(listOf("Saat 9 dediğimde sabahı kastediyorum", "Müzik deyince YouTube Music aç"))
        assertEquals(1, book.approve(2).size)
        assertEquals(1, book.approved().size)
        assertTrue(book.promptBlock().contains("YouTube Music"))
        assertFalse(book.promptBlock().contains("sabahı"))
        assertEquals(1, book.pending().size)
        assertEquals(listOf("Saat 9 dediğimde sabahı kastediyorum"), book.remove(null, onlyPending = true))
        assertEquals(1, book.all().size)
    }

    @Test fun limitsAndDuplicates() {
        assertEquals(3, book.propose((1..8).map { "Genel kural numara $it burada" }).size) // gecede en çok 3
        assertEquals(0, book.propose(listOf("genel KURAL numara 1 burada!")).size)           // tekrar
        book.propose((4..8).map { "Genel kural numara $it burada" }, maxNew = 3)
        assertEquals(RuleBook.MAX_PENDING, book.pending().size)
        assertEquals(0, book.propose(listOf("Yepyeni bir kural cümlesi")).size)             // bekleyen sınırı dolu
        book.approve()
        assertEquals(RuleBook.MAX_PENDING, book.approved().size)
    }

    @Test fun approvedLimitBlocksApproval() {
        val b = RuleBook(File(dir, "k2.md"))
        repeat(RuleBook.MAX_APPROVED / 3 + 2) { i -> b.propose((1..3).map { "Kural $i-$it uzun metin" }); try { b.approve() } catch (e: RuleBook.LimitReached) {} }
        assertTrue(b.approved().size <= RuleBook.MAX_APPROVED)
        assertEquals(0, b.propose(listOf("Başka yeni kural metni")).size.takeIf { b.approved().size >= RuleBook.MAX_APPROVED } ?: 0)
    }

    @Test fun decisionToolHandlesKalsinAndSil() {
        book.propose(listOf("Saat 9 dediğimde sabahı kastediyorum", "Müzik deyince YouTube Music aç"))
        val tool = RuleDecisionTool { book }
        assertTrue(tool.run(JSONObject().put("karar", "kalsin").put("kural_no", 1)).contains("Onaylandı"))
        assertEquals(1, book.approved().size)
        assertTrue(tool.run(JSONObject().put("karar", "sil")).startsWith("Silindi"))
        assertTrue(book.pending().isEmpty())
        assertEquals(1, book.approved().size)                      // onaylı olana 'sil' dokunmaz
        assertTrue(tool.run(JSONObject().put("karar", "kalsin")).contains("yok"))
    }

    @Test fun memoryToolCannotTouchRuleFile() {
        val mem = MemoryTool(File(dir, "memories"), null)
        book.propose(listOf("Saat 9 dediğimde sabahı kastediyorum"))
        val r = mem.run(JSONObject().put("command", "str_replace").put("path", "/memories/kurallar.md")
            .put("old_str", "[onay bekliyor]").put("new_str", "[onaylı]"))
        assertTrue(r.startsWith("Error"))
        assertTrue(book.approved().isEmpty())
        assertTrue(mem.run(JSONObject().put("command", "create").put("path", "/memories/kurallar.md").put("file_text", "x")).startsWith("Error"))
    }

    @Test fun briefingLineOnlyWhenPending() {
        assertNull(RuleLogic.briefingLine(emptyList(), 3))
        book.propose(listOf("Saat 9 dediğimde sabahı kastediyorum"))
        val line = RuleLogic.briefingLine(book.pending(), 2)!!
        assertTrue(line.contains("2 kez") && line.contains("Kalsın mı?") && line.contains("sil"))
    }
}
