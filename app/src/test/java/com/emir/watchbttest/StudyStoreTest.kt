package com.emir.watchbttest

import com.emir.watchbttest.study.StudyStore
import com.emir.watchbttest.study.StudyStore.Verdict
import com.emir.watchbttest.tools.AddCourseTool
import com.emir.watchbttest.tools.AnswerQuestionTool
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class StudyStoreTest {
    private var now = 1_000_000L
    private fun store(): StudyStore {
        val f = File.createTempFile("study", ".json").apply { delete() }
        return StudyStore(f) { now }
    }

    @Test fun wrongGoesToTenMinutes() {
        val s = store(); s.addCourse("VY", "not", listOf("Yığın"))
        val c = s.applyVerdict("VY", "Yığın", Verdict.WRONG)!!
        assertEquals(10.0, c.intervalMin, 0.0)
        assertEquals(now + 600_000, c.nextDue)
    }

    @Test fun correctMultipliesBy2_5() {
        val s = store(); s.addCourse("VY", "not", listOf("Yığın"))
        val a = s.applyVerdict("VY", "Yığın", Verdict.CORRECT)!!
        val b = s.applyVerdict("VY", "Yığın", Verdict.CORRECT)!!
        assertEquals(a.intervalMin * 2.5, b.intervalMin, 1e-6)
        assertTrue(b.score > a.score)
    }

    @Test fun dueAndWeakest() {
        val s = store(); s.addCourse("VY", "not", listOf("A", "B"))
        s.applyVerdict("VY", "A", Verdict.CORRECT)
        assertEquals("B", s.nextToAsk()!!.second.name) // A ileride, B hiç sorulmadı
        assertEquals("B", s.weakest().first().second.name)
        s.applyVerdict("VY", "B", Verdict.WRONG)
        assertNull(s.nextToAsk())
        now += 11 * 60_000
        assertEquals("B", s.nextToAsk()!!.second.name)
    }

    @Test fun persistsAndMerges() {
        val s = store(); s.addCourse("VY", "n1", listOf("A"))
        assertEquals(1, s.addCourse("vy", "n2", listOf("A", "B")))
        assertEquals(listOf("VY"), s.courses())
        assertTrue(s.notes("VY").contains("n1") && s.notes("VY").contains("n2"))
    }

    @Test fun parsers() {
        assertEquals(listOf("A", "B"), AddCourseTool.parseList("```json\n[\"A\", \"B\", \"A\"]\n```"))
        assertTrue(AddCourseTool.parseList("hata").isEmpty())
        assertEquals(Verdict.PARTIAL, AnswerQuestionTool.parseVerdict("KISMEN\nEksik."))
        assertEquals(Verdict.WRONG, AnswerQuestionTool.parseVerdict("yanlış\nx"))
        assertNull(AnswerQuestionTool.parseVerdict("belki"))
    }
}
