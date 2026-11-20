package com.emir.watchbttest

import com.emir.watchbttest.widgets.Panel
import com.emir.watchbttest.widgets.PanelStore
import com.emir.watchbttest.widgets.PanelStore.Row
import com.emir.watchbttest.widgets.PanelStore.Source
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.TimeZone

class PanelStoreTest {
    private val file = File(Files.createTempDirectory("paneltest").toFile(), "panel.json")
    private val store = PanelStore(file)

    @Test fun emptyByDefaultAndSurvivesRestart() {
        assertTrue(store.get().rows.isEmpty())
        store.set("Bugün", listOf(Row("Vize", Source.COUNTDOWN, "2026-12-01"), Row("Ders", Source.STUDY_DUE, "")))
        val again = PanelStore(file).get()
        assertEquals("Bugün", again.title)
        assertEquals(listOf("Vize", "Ders"), again.rows.map { it.label })
        assertEquals(Source.COUNTDOWN, again.rows[0].source)
    }

    @Test fun addRowUpdatesSameLabelAndRespectsLimit() {
        store.set("P", emptyList())
        assertTrue(store.addRow(Row("Hava", Source.WEATHER, "Florya")))
        assertTrue(store.addRow(Row("hava", Source.WEATHER, "Ankara")))
        assertEquals(1, store.get().rows.size)
        assertEquals("Ankara", store.get().rows[0].arg)
        repeat(PanelStore.MAX_ROWS) { store.addRow(Row("s$it", Source.JOB_STATUS, "")) }
        assertEquals(PanelStore.MAX_ROWS, store.get().rows.size)
        assertFalse(store.addRow(Row("fazla", Source.JOB_STATUS, "")))
    }

    @Test fun setDropsBlankLabelsAndCaps() {
        val (spec, dropped) = store.set("", (1..10).map { Row(if (it == 1) " " else "r$it", Source.WEATHER, "") })
        assertEquals("Jarvis", spec.title)
        assertEquals(PanelStore.MAX_ROWS, spec.rows.size)
        assertTrue(dropped >= 1)
    }

    @Test fun clearAndCorruptFile() {
        store.set("X", listOf(Row("a", Source.WEATHER, "")))
        store.clear()
        assertTrue(store.get().rows.isEmpty())
        file.writeText("{bozuk")
        assertTrue(store.get().rows.isEmpty())
    }

    @Test fun jsonShapeAndUnknownSourceIgnored() {
        val o = PanelStore.toJson(PanelStore.Spec("T", listOf(Row("a", Source.CALENDAR_NEXT, ""))))
        assertEquals("calendar_next", o.getJSONArray("rows").getJSONObject(0).getString("source"))
        val parsed = PanelStore.fromJson(JSONObject("""{"title":"T","rows":[{"label":"x","source":"nope"},{"label":"y","source":"weather"}]}"""))
        assertEquals(listOf("y"), parsed.rows.map { it.label })
    }

    @Test fun countdown() {
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm").apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }
        val now = f.parse("2026-11-15 23:30")!!.time
        assertEquals("16 gün", Panel.countdownText("2026-12-01", now))
        assertEquals("yarın", Panel.countdownText("2026-11-16", now))
        assertEquals("bugün", Panel.countdownText("2026-11-15", now))
        assertEquals("geçti", Panel.countdownText("2026-11-01", now))
        assertEquals("tarih anlaşılamadı", Panel.countdownText("yarın", now))
    }

    @Test fun jobStatusText() {
        assertEquals("iş yok", Panel.jobStatus(emptyList(), ""))
        val jobs = listOf(
            JSONObject("""{"title":"Widget","repo":"emir/jarvis","status":"ready"}"""),
            JSONObject("""{"title":"Rapor","repo":"emir/x","status":"report"}""")
        )
        assertEquals("rapor hazır", Panel.jobStatus(jobs, ""))
        assertEquals("hazır, onay bekliyor", Panel.jobStatus(jobs, "widget"))
        assertEquals("iş yok", Panel.jobStatus(jobs, "yok"))
    }

    @Test fun restoreBringsBackPreviousSpec() {
        store.set("Eski", listOf(Row("Vize", Source.COUNTDOWN, "2026-12-01")))
        val before = PanelStore.fromJson(PanelStore.toJson(store.get()))
        store.set("Yeni", listOf(Row("Hava", Source.WEATHER, "")))
        store.restore(before)
        val now = PanelStore(file).get()
        assertEquals("Eski", now.title)
        assertEquals(listOf("Vize"), now.rows.map { it.label })
    }
}
