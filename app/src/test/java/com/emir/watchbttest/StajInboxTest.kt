package com.emir.watchbttest

import com.emir.watchbttest.ideas.StajInbox
import org.junit.Assert.*
import org.junit.Test

class StajInboxTest {
    private fun jobs(text: String) = StajInbox.parse(text)

    @Test fun parseDropsInvalidAndBadJson() {
        assertEquals(1, jobs("""[{"id":"a","title":"Staj"},{"id":"","title":"x"},{"id":"b"}]""").size)
        assertTrue(jobs("bozuk").isEmpty())
    }

    @Test fun mergeFindsOnlyUnseenAndKeepsSeen() {
        val local = jobs("""[{"id":"a","title":"A","date":"2026-11-01"}]""")
        val remote = jobs("""[{"id":"a","title":"A","date":"2026-11-01"},{"id":"b","title":"B","date":"2026-11-02"},{"id":"gorulmus","title":"G"}]""")
        val m = StajInbox.merge(local, remote, setOf("gorulmus"))
        assertEquals(listOf("b"), m.fresh.map { it.optString("id") })
        assertEquals(listOf("a", "b"), m.jobs.map { it.optString("id") })
        assertTrue(m.seen.containsAll(listOf("a", "b", "gorulmus")))
    }

    @Test fun deletedJobIsNotFreshAgain() {
        val remote = jobs("""[{"id":"a","title":"A"}]""")
        assertTrue(StajInbox.merge(emptyList(), remote, setOf("a")).fresh.isEmpty())
    }

    @Test fun localListIsCapped() {
        val remote = StajInbox.parse((1..100).joinToString(",", "[", "]") { """{"id":"$it","title":"T","date":"2026-11-${"%02d".format(it % 28 + 1)}"}""" })
        assertEquals(60, StajInbox.merge(emptyList(), remote, emptySet()).jobs.size)
    }
}
