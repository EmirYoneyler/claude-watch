package com.emir.watchbttest

import com.emir.watchbttest.usage.FeatureLog
import com.emir.watchbttest.voice.LiveBridge
import com.emir.watchbttest.voice.LiveProtocol
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LiveVoiceTest {

    private fun decode(s: String) = s.toByteArray()

    @Test fun setupHasOnlyJarvisYapTool() {
        val s = LiveProtocol.setup("models/x", "Kore").getJSONObject("setup")
        val decls = s.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(1, decls.length())
        assertEquals("jarvis_yap", decls.getJSONObject(0).getString("name"))
        assertEquals("AUDIO", s.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
        assertTrue(s.getJSONObject("systemInstruction").toString().contains("aktarıcı"))
    }

    @Test fun parsesAudioInterruptAndToolCall() {
        val msg = """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"data":"abc"}}]},"interrupted":true,"turnComplete":true},
            "toolCall":{"functionCalls":[{"id":"1","name":"jarvis_yap","args":{"istek":"hava nasıl"}}]}}"""
        val ev = LiveProtocol.parse(msg, ::decode)
        assertTrue(ev.any { it is LiveProtocol.Event.Audio })
        assertTrue(ev.any { it is LiveProtocol.Event.Interrupted })
        assertTrue(ev.any { it is LiveProtocol.Event.TurnComplete })
        val call = ev.filterIsInstance<LiveProtocol.Event.ToolCall>().single()
        assertEquals("hava nasıl", call.args.getString("istek"))
        assertTrue(LiveProtocol.parse("{bozuk", ::decode).isEmpty())
        assertTrue(LiveProtocol.parse("""{"setupComplete":{}}""", ::decode).single() is LiveProtocol.Event.SetupComplete)
    }

    private fun bridge(
        reflex: (String) -> String? = { null },
        claude: (JSONArray, ClaudeClient.Listener) -> List<String>
    ) = LiveBridge(reflex, claude, isYes = { it.contains("evet") })

    @Test fun reflexAnswersWithoutClaude() {
        var called = false
        val b = bridge(reflex = { if (it == "saat kaç") "Saat 10." else null }) { _, _ -> called = true; emptyList() }
        assertEquals("Saat 10.", b.handle("saat kaç").text)
        assertFalse(called)
    }

    @Test fun claudeAnswerReturnsAsText() {
        val b = bridge { msgs, l ->
            assertEquals("user", msgs.getJSONObject(msgs.length() - 1).getString("role"))
            l.onToolStart("get_weather"); l.onSentence("Yarın yağmurlu."); listOf("get_weather")
        }
        val r = b.handle("yarın hava")
        assertEquals("Yarın yağmurlu.", r.text)
        assertFalse(r.longJob)
        assertEquals(2, b.transcript().size)
    }

    @Test fun delegatedJobMarksLongJob() {
        val b = bridge { _, l -> l.onToolStart("delegate_task"); l.onSentence("İş açıldı."); emptyList() }
        val r = b.handle("şu repoda bir hata düzelt")
        assertTrue(r.longJob)
        assertTrue(r.text.contains("Başladım, bitince haber veririm"))
    }

    @Test fun confirmQuestionIsRelayedThenRerunWithAnswer() {
        var confirmedWith: Boolean? = null
        val b = bridge { _, l ->
            val ok = l.confirm("Maili göndereyim mi?")
            confirmedWith = ok
            if (ok) l.onSentence("Gönderdim.")
            emptyList()
        }
        val first = b.handle("Ali'ye mail at")
        assertTrue(first.asked)
        assertTrue(first.text.contains("Maili göndereyim mi?"))
        assertEquals(false, confirmedWith)
        val second = b.handle("evet")
        assertEquals(true, confirmedWith)
        assertEquals("Gönderdim.", second.text)
    }

    @Test fun claudeFailureIsReportedNotThrown() {
        val b = bridge { _, _ -> throw RuntimeException("boom") }
        val r = b.handle("bir şey")
        assertFalse(r.ok)
    }

    @Test fun metricsSummaryAndClear() {
        val dir = createTempDir("livevoice")
        FeatureLog.init(File(dir, "l.tsv"), File(dir, "t.txt"), File(dir, "m.tsv"))
        val now = System.currentTimeMillis()
        listOf(900L, 1500L, 700L).forEach { FeatureLog.recordMetric(FeatureLog.M_FIRST_SOUND, it, FeatureLog.ENGINE_LIVE, now) }
        FeatureLog.recordMetric(FeatureLog.M_FIRST_SOUND, 3000, FeatureLog.ENGINE_CLASSIC, now)
        FeatureLog.recordMetric(FeatureLog.M_BARGE_OK, 1, FeatureLog.ENGINE_LIVE, now)
        val live = FeatureLog.metricSummary(FeatureLog.M_FIRST_SOUND, FeatureLog.ENGINE_LIVE)!!
        assertEquals(3, live.count); assertEquals(900L, live.median); assertEquals(1500L, live.max)
        assertEquals(3000L, FeatureLog.metricSummary(FeatureLog.M_FIRST_SOUND, FeatureLog.ENGINE_CLASSIC)!!.median)
        // yeniden yükleme
        FeatureLog.init(File(dir, "l.tsv"), File(dir, "t.txt"), File(dir, "m.tsv"))
        assertEquals(5, FeatureLog.metricCount())
        assertEquals(1L, FeatureLog.metricTotal(FeatureLog.M_BARGE_OK, FeatureLog.ENGINE_LIVE))
        FeatureLog.clearMetrics()
        assertNull(FeatureLog.metricSummary(FeatureLog.M_FIRST_SOUND, FeatureLog.ENGINE_LIVE))
    }
}
