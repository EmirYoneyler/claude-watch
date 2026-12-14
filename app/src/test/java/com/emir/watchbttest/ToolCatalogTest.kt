package com.emir.watchbttest

import com.emir.watchbttest.tools.AssistantTool
import com.emir.watchbttest.tools.ToolCatalog
import com.emir.watchbttest.tools.ToolRegistry
import com.emir.watchbttest.tools.objectSchema
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ToolCatalogTest {

    /** Kaynak dosyalardaki bütün sabit araç adları (`override val name = "..."`). */
    private fun sourceToolNames(): Set<String> {
        val dir = listOf("src/main/java/com/emir/watchbttest/tools", "app/src/main/java/com/emir/watchbttest/tools")
            .map(::File).first { it.isDirectory }
        val re = Regex("""override val name\s*=\s*"([^"]+)"""")
        return dir.walkTopDown().filter { it.extension == "kt" }
            .flatMap { f -> re.findAll(f.readText()).map { it.groupValues[1] } }.toSet()
    }

    @Test fun everyToolIsInCoreOrDrawer() {
        val names = sourceToolNames()
        assertTrue("araç adı bulunamadı; test yolu bozuk", names.size > 40)
        val unknown = names.filter { it !in ToolCatalog.CORE && it !in ToolCatalog.KEYWORDS }
        assertTrue("Çekirdekte ya da çekmecede (KEYWORDS) olmayan araçlar: $unknown", unknown.isEmpty())
    }

    @Test fun catalogHasNoGhostsOrOverlap() {
        val names = sourceToolNames()
        val ghosts = (ToolCatalog.CORE + ToolCatalog.KEYWORDS.keys).filter { it !in names }
        assertTrue("Kaynakta olmayan araç adları: $ghosts", ghosts.isEmpty())
        assertTrue(ToolCatalog.CORE.intersect(ToolCatalog.KEYWORDS.keys).isEmpty())
    }

    @Test fun drawerToolsHaveSeveralTurkishKeywords() {
        ToolCatalog.KEYWORDS.forEach { (name, k) ->
            val words = k.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            assertTrue("$name için en az 2 anahtar kelime olmalı", words.size >= 2)
        }
    }

    @Test fun coreStaysSmall() {
        assertTrue(ToolCatalog.CORE.size in 6..12)
        listOf("set_timer", "get_weather", "play_music", "memory", "undo_last", "schedule_call", "job_status")
            .forEach { assertTrue(it, it in ToolCatalog.CORE) }
    }

    @Test fun toolSearchSupportCheck() {
        assertTrue(ToolCatalog.supportsToolSearch("claude-haiku-5-5"))
        assertTrue(ToolCatalog.supportsToolSearch("claude-sonnet-5-5"))
        assertFalse(ToolCatalog.supportsToolSearch("claude-3-5-haiku-latest"))
    }

    private class Fake(override val name: String) : AssistantTool {
        override val description = "açıklama $name"
        override val inputSchema: JSONObject = objectSchema()
        override fun run(input: JSONObject) = "ok"
    }

    private fun registry(on: Boolean) =
        ToolRegistry(listOf(Fake("get_weather"), Fake("sozlerim"), Fake("list_events")), 0, { emptyList() }, { on })

    @Test fun drawerDefinitionsDeferNonCoreAndKeepCoreLoaded() {
        val arr = registry(true).definitions(null, drawer = true)
        val byName = (0 until arr.length()).map { arr.getJSONObject(it) }.associateBy { it.getString("name") }
        assertEquals(ToolCatalog.SEARCH_TYPE, byName.getValue(ToolCatalog.SEARCH_NAME).getString("type"))
        assertFalse(byName.getValue("get_weather").has("defer_loading"))
        assertTrue(byName.getValue("get_weather").has("cache_control"))
        assertTrue(byName.getValue("sozlerim").getBoolean("defer_loading"))
        assertTrue(byName.getValue("sozlerim").getString("description").contains("söz"))
        assertFalse(byName.getValue(ToolCatalog.SEARCH_NAME).has("defer_loading"))
    }

    @Test fun fullListUnchangedWhenDrawerOff() {
        val arr = registry(false).definitions(null, drawer = false)
        assertEquals(3, arr.length())
        (0 until arr.length()).forEach { assertFalse(arr.getJSONObject(it).has("defer_loading")) }
    }

    @Test fun drawerActiveRespectsFlagModelOnlyAndBreaker() {
        val on = registry(true)
        assertTrue(on.drawerActive("claude-haiku-5-5"))
        assertFalse(on.drawerActive("claude-haiku-5-5", setOf("get_weather")))
        assertFalse(on.drawerActive("claude-3-5-haiku-latest"))
        assertFalse(registry(false).drawerActive("claude-haiku-5-5"))
        on.disableDrawer()
        assertFalse(on.drawerActive("claude-haiku-5-5"))
    }
}
