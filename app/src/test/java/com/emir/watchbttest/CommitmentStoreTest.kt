package com.emir.watchbttest

import com.emir.watchbttest.commitments.CommitmentInbox
import com.emir.watchbttest.commitments.CommitmentLogic
import com.emir.watchbttest.commitments.CommitmentStore
import com.emir.watchbttest.tools.ActionJournal
import com.emir.watchbttest.tools.CommitmentAddTool
import com.emir.watchbttest.tools.CommitmentCloseTool
import com.emir.watchbttest.tools.CommitmentListTool
import com.emir.watchbttest.tools.CommitmentPostponeTool
import com.emir.watchbttest.tools.Undoer
import com.emir.watchbttest.tools.ToolRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CommitmentStoreTest {
    private val dir = Files.createTempDirectory("sozdefteri").toFile()
    private var now = CommitmentLogic.parseDue("2025-01-30 10:00")
    private val store = CommitmentStore(File(dir, "c.json")) { now }
    private val journal = ActionJournal(File(dir, "j.json")) { now }

    private fun day(s: String) = CommitmentLogic.parseDue(s)

    @Test fun addsPersistAndDedupe() {
        val e = store.add("Ahmet", "dosyayı göndermek", day("2025-01-31"), "klavye", false)!!
        assertNull(store.add("ahmet", "Dosyayı göndermek", 0, "klavye", false))
        assertNull(store.add("Ali", "   ", 0, "klavye", false))
        val again = CommitmentStore(File(dir, "c.json")) { now }
        assertEquals(1, again.all().size)
        assertEquals("Ahmet", again.all()[0].to)
        assertEquals(e.id, again.all()[0].id)
    }

    @Test fun openForMatchesNamesWithSuffixAndAccents() {
        store.add("Şule", "aramak", 0, "klavye", false)
        store.add("Ahmet", "dosya", 0, "klavye", false)
        assertEquals(1, store.openFor("Ahmet'e").size)
        assertEquals(1, store.openFor("sule").size)
        assertEquals(0, store.openFor("Veli").size)
        assertEquals(0, store.openFor("").size)
    }

    @Test fun closedAreKeptThenPruned() {
        val e = store.add("Ahmet", "dosya", 0, "klavye", false)!!
        assertTrue(store.close(e.id))
        assertEquals(0, store.open().size)
        assertEquals(1, store.all().size)
        now += CommitmentStore.CLOSED_KEEP_MS + 1000
        store.add("Ali", "ara", 0, "klavye", false) // ekleme eski kapalıları temizler
        assertEquals(listOf("Ali"), store.all().map { it.to })
    }

    @Test fun promiseSentencesFilterOutOrdinaryText() {
        val text = "Bugün hava çok güzel. Akşam seni ararım. Toplantı kaçta? Yarın dosyayı atarım!"
        val s = CommitmentLogic.promiseSentences(text)
        assertEquals(listOf("Akşam seni ararım.", "Yarın dosyayı atarım!"), s)
        assertTrue(CommitmentLogic.promiseSentences("Merhaba nasılsın, ben iyiyim.").isEmpty())
        assertEquals(1, CommitmentLogic.promiseSentences("Hafta sonu bakacağım.").size)
    }

    @Test fun inboxStoresOnlyPromiseSentencesAndClears() {
        val inbox = CommitmentInbox(File(dir, "in.json")) { now }
        assertEquals(0, inbox.addFrom("klavye", "Selam, nasılsın? Kod şu: 1234"))
        assertFalse(File(dir, "in.json").exists())
        assertEquals(1, inbox.addFrom("klavye", "Selam. Yarın dosyayı atarım."))
        assertEquals(listOf("Yarın dosyayı atarım."), inbox.items().map { it.sentence })
        val t = now
        now += 1000
        inbox.addFrom("klavye", "Akşam ararım.")
        inbox.removeUpTo(t)
        assertEquals(listOf("Akşam ararım."), inbox.items().map { it.sentence })
        now += CommitmentInbox.KEEP_MS + 1
        assertTrue(inbox.items().isEmpty())
    }

    @Test fun parseMarksUnsureOnesForVerification() {
        val raw = "Tamam: {\"sozler\":[" +
            "{\"kime\":\"Ahmet\",\"ne\":\"dosyayı göndermek\",\"son_tarih\":\"2025-01-31\",\"teyit\":false}," +
            "{\"kime\":\"\",\"ne\":\"bakmak\",\"son_tarih\":\"\",\"teyit\":false}," +
            "{\"kime\":\"Ali\",\"ne\":\"aramak\",\"son_tarih\":\"yarın akşam\",\"teyit\":false}," +
            "{\"kime\":\"Veli\",\"ne\":\"\",\"teyit\":false}]}"
        val c = CommitmentLogic.parse(raw, now)
        assertEquals(3, c.size)
        assertFalse(c[0].verify)
        assertEquals(day("2025-01-31"), c[0].due)
        assertTrue(c[1].verify) // kime yok
        assertTrue(c[2].verify) // tarih okunamadı
        assertEquals(0L, c[2].due)
        assertTrue(CommitmentLogic.parse("söz yok", now).isEmpty())
        assertTrue(CommitmentLogic.parse("{\"sozler\":[]}", now).isEmpty())
    }

    @Test fun briefingListsTodayLateAndUnsure() {
        assertNull(CommitmentLogic.briefingLine(emptyList(), now))
        store.add("Ahmet", "dosyayı göndermek", day("2025-01-30 19:00"), "klavye", false)
        store.add("Ali", "aramak", day("2025-01-28"), "klavye", true)
        store.add("Veli", "bakmak", day("2025-02-10"), "klavye", false)
        val line = CommitmentLogic.briefingLine(store.open(), now)!!
        assertTrue(line, line.contains("Bugün vadesi gelen sözlerin: Ahmet için dosyayı göndermek"))
        assertTrue(line, line.contains("Vadesi geçmiş 1 söz"))
        assertTrue(line, line.contains("1 söz teyit bekliyor"))
        assertFalse(line, line.contains("Veli"))
        // yalnızca ileri tarihli söz varsa brifing sessiz kalır
        val quiet = CommitmentStore(File(dir, "q.json")) { now }
        quiet.add("Veli", "bakmak", day("2025-02-10"), "klavye", true)
        assertNull(CommitmentLogic.briefingLine(quiet.open(), now))
    }

    @Test fun dueLabelsAndPostponeKeepClock() {
        assertEquals("bugün 19:00", CommitmentLogic.dueLabel(day("2025-01-30 19:00"), now))
        assertEquals("yarın", CommitmentLogic.dueLabel(day("2025-01-31"), now))
        assertEquals("tarihsiz", CommitmentLogic.dueLabel(0, now))
        val tomorrow = CommitmentLogic.parseDay("yarin", now)!!
        assertEquals(day("2025-01-31"), tomorrow)
        assertEquals(day("2025-01-31 19:00"), CommitmentLogic.postponeTo(day("2025-01-30 19:00"), tomorrow))
        assertEquals(day("2025-01-31"), CommitmentLogic.postponeTo(0, tomorrow))
        assertEquals(day("2025-02-05"), CommitmentLogic.parseDay("2025-02-05", now))
        assertNull(CommitmentLogic.parseDay("bilmem", now))
    }

    private val registry = ToolRegistry(
        listOf(CommitmentListTool({ store }), CommitmentAddTool({ store }, { journal }, { now }), CommitmentCloseTool({ store }, { journal }, { now }),
            CommitmentPostponeTool({ store }, { journal }, { now })), 0
    )

    private fun call(tool: String, vararg kv: Pair<String, Any>): String {
        val o = JSONObject(); kv.forEach { o.put(it.first, it.second) }
        return registry.find(tool)!!.run(o)
    }

    @Test fun closeAndUndoThroughJournal() {
        call("soz_ekle", "kime" to "Ahmet", "ne" to "dosyayı göndermek", "son_tarih" to "2025-01-31")
        assertTrue(call("sozlerim").contains("Ahmet: dosyayı göndermek"))
        assertTrue(call("soz_kapat", "kime" to "Ahmet'e").startsWith("Söz kapatıldı"))
        assertEquals(0, store.open().size)
        val r = Undoer.undo(journal, registry, journal.lastPending()!!)
        assertTrue(r.message, r.done)
        assertEquals(1, store.open().size)
        // eklemeyi de geri al: söz silinir
        Undoer.undo(journal, registry, journal.lastPending()!!)
        assertEquals(0, store.all().size)
    }

    @Test fun postponeAndUndoRestoresDate() {
        call("soz_ekle", "kime" to "Ahmet", "ne" to "dosya", "son_tarih" to "2025-01-30 19:00")
        assertTrue(call("soz_ertele", "kime" to "Ahmet", "tarih" to "yarin").startsWith("Söz ertelendi"))
        assertEquals(day("2025-01-31 19:00"), store.all()[0].due)
        Undoer.undo(journal, registry, journal.lastPending()!!)
        assertEquals(day("2025-01-30 19:00"), store.all()[0].due)
    }

    @Test fun ambiguousOrMissingTargetsAskInsteadOfGuessing() {
        assertEquals("Açık söz yok.", call("soz_kapat"))
        call("soz_ekle", "kime" to "Ahmet", "ne" to "dosya")
        call("soz_ekle", "kime" to "Ahmet", "ne" to "fatura")
        val msg = call("soz_ertele", "kime" to "Ahmet", "tarih" to "yarin")
        assertTrue(msg, msg.startsWith("Birden çok söz var"))
        assertTrue(call("soz_ertele", "tarih" to "yarin").startsWith("Birden çok"))
        assertTrue(call("soz_kapat", "kime" to "Veli").contains("bulamadım"))
        assertEquals(2, store.open().size)
        assertTrue(call("soz_ertele", "tarih" to "bilmem").contains("anlayamadım"))
    }
}
