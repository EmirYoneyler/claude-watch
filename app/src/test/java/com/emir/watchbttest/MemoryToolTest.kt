package com.emir.watchbttest

import com.emir.watchbttest.tools.MemoryTool
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MemoryToolTest {
    private val base: File = Files.createTempDirectory("memtest").toFile()
    private val root = File(base, "memories")
    private val tool = MemoryTool(root)

    private fun run(vararg kv: Pair<String, Any>): String =
        tool.run(JSONObject().apply { kv.forEach { (k, v) -> put(k, v) } })

    @Test fun definitionIsAnthropicMemoryTool() {
        val d = tool.definition()
        assertEquals("memory_20250818", d.getString("type"))
        assertEquals("memory", d.getString("name"))
        assertFalse(d.has("input_schema"))
    }

    @Test fun createViewEditDeleteRename() {
        assertTrue(run("command" to "create", "path" to "/memories/a.md", "file_text" to "bir\niki\n").startsWith("File created"))
        assertTrue(run("command" to "view", "path" to "/memories/a.md").contains("     2\tiki"))
        assertTrue(run("command" to "view", "path" to "/memories").contains("/memories/a.md"))
        assertTrue(run("command" to "str_replace", "path" to "/memories/a.md", "old_str" to "iki", "new_str" to "üç").startsWith("The memory file has been edited"))
        assertTrue(run("command" to "insert", "path" to "/memories/a.md", "insert_line" to 0, "insert_text" to "sıfır").startsWith("The file"))
        assertEquals("sıfır\nbir\nüç\n", File(root, "a.md").readText())
        assertTrue(run("command" to "rename", "old_path" to "/memories/a.md", "new_path" to "/memories/b.md").startsWith("Successfully renamed"))
        assertTrue(run("command" to "delete", "path" to "/memories/b.md").startsWith("Successfully deleted"))
        assertTrue(tool.listFiles().isEmpty())
    }

    @Test fun strReplaceRejectsAmbiguousAndMissing() {
        run("command" to "create", "path" to "/memories/a.md", "file_text" to "x\nx\n")
        assertTrue(run("command" to "str_replace", "path" to "/memories/a.md", "old_str" to "x", "new_str" to "y").contains("Multiple occurrences"))
        assertTrue(run("command" to "str_replace", "path" to "/memories/a.md", "old_str" to "z", "new_str" to "y").contains("did not appear"))
    }

    @Test fun rejectsTraversalAndOutsidePaths() {
        File(base, "secret.txt").writeText("gizli")
        val bad = listOf(
            "/memories/../secret.txt", "/memories/..", "/etc/passwd", "memories/a.md", "/memories/%2e%2e/secret.txt",
            "/memories\\..\\secret.txt", "/memoriesx/a.md", "/memories/./a.md", "/memories//a.md", "/memories/.gizli.md", "../secret.txt"
        )
        for (p in bad) {
            for (cmd in listOf("view", "create", "delete")) {
                val out = run("command" to cmd, "path" to p, "file_text" to "x")
                assertTrue("$cmd $p -> $out", out.startsWith("Error") || out.contains("does not exist"))
            }
        }
        assertEquals("gizli", File(base, "secret.txt").readText())
        assertTrue(run("command" to "rename", "old_path" to "/memories/a.md", "new_path" to "/memories/../x.md").startsWith("Error"))
        assertTrue(run("command" to "delete", "path" to "/memories").startsWith("Error"))
    }

    @Test fun rejectsSymlinkEscape() {
        val outside = File(base, "outside").apply { mkdirs() }
        File(outside, "s.md").writeText("gizli")
        root.mkdirs()
        Files.createSymbolicLink(File(root, "link").toPath(), outside.toPath())
        assertTrue(run("command" to "view", "path" to "/memories/link/s.md").startsWith("Error"))
        assertTrue(run("command" to "create", "path" to "/memories/link/n.md", "file_text" to "x").startsWith("Error"))
        assertFalse(File(outside, "n.md").exists())
    }

    @Test fun onlyPlainTextFiles() {
        assertTrue(run("command" to "create", "path" to "/memories/a.sh", "file_text" to "x").startsWith("Error"))
    }

    @Test fun enforcesSizeLimits() {
        val big = "a".repeat(MemoryTool.MAX_FILE_CHARS + 1)
        assertTrue(run("command" to "create", "path" to "/memories/big.md", "file_text" to big).contains("too large"))
        repeat(MemoryTool.MAX_FILES) { assertTrue(run("command" to "create", "path" to "/memories/f$it.md", "file_text" to "x").startsWith("File created")) }
        assertTrue(run("command" to "create", "path" to "/memories/extra.md", "file_text" to "x").contains("too many"))
    }

    @Test fun totalSizeLimit() {
        val chunk = "a".repeat(MemoryTool.MAX_FILE_CHARS)
        var i = 0
        while (run("command" to "create", "path" to "/memories/t$i.md", "file_text" to chunk).startsWith("File created")) i++
        assertTrue(i * MemoryTool.MAX_FILE_CHARS <= MemoryTool.MAX_TOTAL_BYTES)
        assertTrue(i > 0)
    }

    @Test fun appendLineKeepsFileBounded() {
        repeat(400) { assertTrue(tool.appendLine(MemoryTool.IDEA_FEEDBACK_PATH, "- satır $it " + "x".repeat(40))) }
        val text = tool.readFile(MemoryTool.IDEA_FEEDBACK_PATH)!!
        assertTrue(text.length <= MemoryTool.MAX_FILE_CHARS)
        assertTrue(text.contains("satır 399"))
    }

    @Test fun deleteAllEmptiesMemory() {
        run("command" to "create", "path" to "/memories/d/a.md", "file_text" to "x")
        assertEquals(1, tool.deleteAll())
        assertTrue(tool.listFiles().isEmpty())
    }
}
