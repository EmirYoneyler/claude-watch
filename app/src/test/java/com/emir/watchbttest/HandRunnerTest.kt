package com.emir.watchbttest

import com.emir.watchbttest.hands.HandRunner
import com.emir.watchbttest.hands.HandScript
import com.emir.watchbttest.hands.HandStore
import com.emir.watchbttest.hands.JsEngine
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class HandRunnerTest {

    private fun hand(domains: List<String> = listOf("okul.edu.tr"), code: String = "return 'x';") =
        HandStore.Hand("yemek", "Yemekhane menüsü", JSONObject().put("type", "object"), domains, null, code)

    private fun ok(value: String = "tamam") = JSONObject().put("ok", true).put("value", value).toString()
    private fun need(url: String) = JSONObject().put("need", url).toString()

    @Test fun deniedDomainIsRejectedAndNeverFetched() {
        var fetched = false
        val runner = HandRunner({ need("https://evil.example.com/steal") }, { _, _ -> fetched = true; "x" })
        val r = runner.run(hand(), JSONObject(), emptyMap())
        assertFalse(r.ok)
        assertTrue(r.error, r.error.contains("İzinsiz alan adı"))
        assertFalse("izinsiz adrese istek gitmemeli", fetched)
    }

    @Test fun lookalikeAndIpHostsAreRejected() {
        val d = listOf("okul.edu.tr")
        assertTrue(HandStore.hostAllowed("okul.edu.tr", d))
        assertTrue(HandStore.hostAllowed("yemek.okul.edu.tr", d))
        assertFalse(HandStore.hostAllowed("evilokul.edu.tr", d))
        assertFalse(HandStore.hostAllowed("okul.edu.tr.evil.com", d))
        assertFalse(HandStore.hostAllowed("127.0.0.1", listOf("127.0.0.1")))
        assertFalse(HandStore.hostAllowed("localhost", listOf("localhost")))
        for (u in listOf("file:///etc/passwd", "https://user:pw@okul.edu.tr/", "ftp://okul.edu.tr/")) {
            val r = HandRunner({ need(u) }, { _, _ -> "x" }).run(hand(), JSONObject(), emptyMap())
            assertFalse(u, r.ok)
        }
    }

    @Test fun allowedDomainIsFetchedThenScriptReplaysWithBody() {
        val fetched = mutableListOf<String>()
        val engine = JsEngine { script ->
            if (script.contains("MENU-GELDI")) ok("Bugün: mercimek") else need("https://yemek.okul.edu.tr/menu")
        }
        val r = HandRunner(engine, { url, _ -> fetched += url; "MENU-GELDI" }).run(hand(), JSONObject(), emptyMap())
        assertTrue(r.error, r.ok)
        assertEquals("Bugün: mercimek", r.value)
        assertEquals(listOf("https://yemek.okul.edu.tr/menu"), fetched)
    }

    @Test fun timeoutStopsTheHand() {
        var interrupted = false
        val engine = JsEngine {
            try { Thread.sleep(30_000) } catch (e: InterruptedException) { interrupted = true; throw e }
            ok()
        }
        val t0 = System.currentTimeMillis()
        val r = HandRunner(engine, { _, _ -> "" }, timeoutMs = 300).run(hand(), JSONObject(), emptyMap())
        assertFalse(r.ok)
        assertTrue(r.error, r.error.contains("bitmedi"))
        assertTrue("zaman aşımı hızlı olmalı", System.currentTimeMillis() - t0 < 5_000)
        Thread.sleep(200)
        assertTrue("motor iş parçacığı kesilmeli", interrupted)
    }

    @Test fun tooManyFetchesAreCut() {
        var n = 0
        val r = HandRunner({ need("https://okul.edu.tr/${n++}") }, { _, _ -> "x" }).run(hand(), JSONObject(), emptyMap())
        assertFalse(r.ok)
        assertTrue(r.error, r.error.contains("en çok"))
    }

    @Test fun panelAndStoreAreLimited() {
        val panel = org.json.JSONArray().apply { for (i in 1..9) put(org.json.JSONArray().put("e$i").put("v$i")) }
        val engine = JsEngine { JSONObject().put("ok", true).put("value", "v").put("panel", panel).put("store", JSONObject().put("k", "1")).toString() }
        val r = HandRunner(engine, { _, _ -> "" }).run(hand(), JSONObject(), emptyMap())
        assertEquals(HandStore.MAX_PANEL, r.panel!!.size)
        assertEquals("1", r.store!!["k"])
    }

    @Test fun scriptEmbedsEnvAndCode() {
        val s = HandScript.build("return input.a;", JSONObject().put("input", JSONObject().put("a", "x y")).put("store", JSONObject()).put("http", JSONObject()))
        assertTrue(s.contains("return input.a;"))
        assertFalse("satır ayırıcı kaçırılmalı", s.contains(" "))
    }

    // ---------- Bildirim dosyası ----------

    private fun dir(): File = Files.createTempDirectory("hands").toFile()

    @Test fun validHandRoundTrips() {
        val d = dir()
        val st = HandStore(File(d, "hands"))
        st.save(hand(code = "return 1;"))
        val h = st.get("yemek")!!
        assertEquals("return 1;", h.code)
        assertEquals(listOf("okul.edu.tr"), h.domains)
        assertTrue(st.problems().isEmpty())
    }

    @Test fun brokenManifestHandIsNotLoaded() {
        val root = File(dir(), "hands").apply { mkdirs() }
        val st = HandStore(root)
        // JSON bozuk
        File(root, "a_el.js").writeText("return 1;"); File(root, "a_el.json").writeText("{ bozuk")
        // alan adları liste değil
        File(root, "b_el.js").writeText("return 1;"); File(root, "b_el.json").writeText("""{"name":"b_el","description":"d","domains":"okul.edu.tr"}""")
        // ad uyuşmuyor
        File(root, "c_el.js").writeText("return 1;"); File(root, "c_el.json").writeText("""{"name":"baska","description":"d","domains":[]}""")
        // geçersiz alan adı (IP)
        File(root, "d_el.js").writeText("return 1;"); File(root, "d_el.json").writeText("""{"name":"d_el","description":"d","domains":["10.0.0.1"]}""")
        // betik dosyası yok
        File(root, "e_el.json").writeText("""{"name":"e_el","description":"d","domains":[]}""")
        // bildirimi olmayan betik
        File(root, "f_el.js").writeText("return 1;")
        // geçersiz zamanlama
        File(root, "g_el.js").writeText("return 1;"); File(root, "g_el.json").writeText("""{"name":"g_el","description":"d","domains":[],"schedule":"yarın"}""")
        // sağlam
        File(root, "iyi_el.js").writeText("return 1;"); File(root, "iyi_el.json").writeText("""{"name":"iyi_el","description":"d","domains":["okul.edu.tr"]}""")

        assertEquals(listOf("iyi_el"), st.list().map { it.name })
        assertEquals(setOf("a_el", "b_el", "c_el", "d_el", "e_el", "f_el", "g_el"), st.problems().map { it.name }.toSet())
        assertNull(st.get("a_el"))
    }

    @Test fun invalidHandIsNotSaved() {
        val st = HandStore(File(dir(), "hands"))
        assertThrows(HandStore.HandException::class.java) { st.save(hand().let { HandStore.Hand("Kötü Ad", it.description, it.inputSchema, it.domains, null, it.code) }) }
        assertThrows(HandStore.HandException::class.java) { st.save(hand(domains = listOf("https://okul.edu.tr/x"))) }
        assertThrows(HandStore.HandException::class.java) { st.save(hand(code = "x".repeat(HandStore.MAX_CODE + 1))) }
        assertTrue(st.list().isEmpty())
    }

    @Test fun runStateAndDueScheduling() {
        var now = HandStore.todayAt("09:00", System.currentTimeMillis())!!
        val st = HandStore(File(dir(), "hands")) { now }
        st.save(HandStore.Hand("sabah", "Menü", JSONObject().put("type", "object"), emptyList(), "08:00", "return 1;"))
        assertEquals(1, st.due().size)
        st.recordRun("sabah", true, "", "mercimek", listOf("Menü" to "mercimek"), mapOf("k" to "v"))
        assertTrue(st.due().isEmpty())
        assertEquals(listOf("Menü: mercimek".let { "Menü" to "mercimek" }), st.panelLines())
        assertEquals(1, st.briefingLines().size)
        // hatalı çalışma panel/depoyu bozmaz, hatayı saklar
        st.recordRun("sabah", false, "site değişti", "", null, null)
        assertEquals("site değişti", st.state("sabah").lastError)
        assertEquals("v", st.state("sabah").store["k"])
        assertTrue(st.briefingLines().isEmpty())
        assertTrue(st.delete("sabah"))
        assertTrue(st.list().isEmpty())
    }
}
