package com.emir.watchbttest

import com.emir.watchbttest.usage.FeatureLog
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ModelChoiceTest {

    @Test fun deepPhrasesAreCaught() {
        listOf(
            "derin düşün", "Derin düşün, bu teklifi karşılaştır", "bunu iyice düşün", "acele etme", "Acele etme lütfen",
            "uzun uzun düşün", "derin düşünerek söyle", "hey jarvis derin düşün"
        ).forEach { assertTrue("'$it'", Reflex.wantsDeep(it)) }
    }

    @Test fun ordinaryOrNegatedSentencesAreNot() {
        listOf(
            "saat kaç", "derin düşünme", "acele et", "bu derin bir göl", "yarın hava nasıl", "düşünüyorum", ""
        ).forEach { assertFalse("'$it'", Reflex.wantsDeep(it)) }
    }

    @Test fun deepPhraseIsNotAReflex() {
        assertNull(Reflex.match("derin düşün"))
    }

    @Test fun firstTurnDecidesAndModelNeverChangesMidConversation() {
        FeatureLog.init(File(createTempDir("modelchoice"), "l.tsv"), File(createTempDir("modelchoice"), "t.txt"))
        val c = ModelChoice()
        assertEquals(Config.MODEL_DEEP, c.forTurn("derin düşün, bunu çöz", FeatureLog.VOICE))
        assertEquals(Config.MODEL_DEEP, c.forTurn("teşekkürler", FeatureLog.VOICE))
        assertEquals(1, FeatureLog.modelSwitchCount())

        c.reset()
        assertEquals(Config.MODEL_FAST, c.forTurn("merhaba", FeatureLog.VOICE))
        // ortada söylenen ifade modeli değiştirmez ve kayıt yazmaz
        assertEquals(Config.MODEL_FAST, c.forTurn("şimdi derin düşün", FeatureLog.VOICE))
        assertEquals(1, FeatureLog.modelSwitchCount())
    }

    @Test fun carriedConversationStaysLocked() {
        val c = ModelChoice()
        c.reset(startLocked = true)
        assertEquals(Config.MODEL_FAST, c.forTurn("derin düşün", FeatureLog.VOICE))
    }

    @Test fun modelSwitchIsNotAToolRow() {
        FeatureLog.init(File(createTempDir("modelchoice"), "l.tsv"), File(createTempDir("modelchoice"), "t.txt"))
        FeatureLog.record(FeatureLog.MODEL_SWITCH, true, FeatureLog.VOICE)
        assertTrue(FeatureLog.counts().isEmpty())
        assertEquals(1, FeatureLog.modelSwitchCount())
    }

    @Test fun costIsSplitPerModel() {
        val b = Usage.Bucket()
        b.add(Usage.Delta(1_000_000, 0, 0, 1_000_000, 0, 1, Config.MODEL_FAST))   // 0.10 + 0.50
        b.add(Usage.Delta(1_000_000, 0, 0, 1_000_000, 0, 1, Config.MODEL_DEEP))   // 2 + 10
        assertEquals(12.6, b.total.cost(), 1e-9)
        assertEquals(0.6, b.byModel[Config.MODEL_FAST]!!.cost(), 1e-9)
        assertEquals(12.0, b.byModel[Config.MODEL_DEEP]!!.cost(), 1e-9)
        // kayda yazıp geri okuyunca değişmez
        val back = Usage.Bucket().also { it.addEntry(JSONObject(b.toJson().toString())) }
        assertEquals(12.6, back.total.cost(), 1e-9)
        assertEquals(2, back.byModel.size)
    }

    @Test fun legacyEntryCountsAsFastModel() {
        val legacy = JSONObject().put("in", 1_000_000).put("out", 1_000_000).put("req", 3)
        val m = Usage.modelsOf(legacy)
        assertEquals(setOf(Config.MODEL_FAST), m.keys)
        assertEquals(0.6, m[Config.MODEL_FAST]!!.cost(), 1e-9)
    }
}
