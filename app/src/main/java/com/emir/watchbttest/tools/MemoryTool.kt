package com.emir.watchbttest.tools

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Claude API'nin hafıza aracı (memory_20250818): Claude /memories altındaki dosyaları okuyup yazar.
 * Dosyalar yalnızca telefonda, uygulama klasöründe (filesDir/memories) durur. Boyut sınırları
 * hem maliyeti hem de bağlamı küçük tutar. Klasör dışına çıkan yollar reddedilir.
 */
class MemoryTool(context: Context) : AssistantTool {

    private val root: File = File(context.applicationContext.filesDir, DIR).apply { mkdirs() }
    private val rootPath = root.canonicalFile

    override val name = "memory"
    override val description = "" // tanımı Anthropic'te; bu alan kullanılmaz
    override val inputSchema: JSONObject = JSONObject()

    /** Anthropic'in hazır araç tipi: şema göndermeye gerek yok. */
    override fun definition(): JSONObject = JSONObject().put("type", "memory_20250818").put("name", "memory")

    override fun run(input: JSONObject): String = synchronized(LOCK) {
        try {
            when (val cmd = input.optString("command")) {
                "view" -> view(input.optString("path", "/memories"), input.optJSONArray("view_range")?.let { it.optInt(0) to it.optInt(1) })
                "create" -> create(input.optString("path"), input.optString("file_text"))
                "str_replace" -> strReplace(input.optString("path"), input.optString("old_str"), input.optString("new_str"))
                "insert" -> insert(input.optString("path"), input.optInt("insert_line"), input.optString("insert_text"))
                "delete" -> delete(input.optString("path"))
                "rename" -> rename(input.optString("old_path"), input.optString("new_path"))
                else -> "Hata: bilinmeyen komut: $cmd"
            }
        } catch (e: IllegalArgumentException) {
            "Hata: ${e.message}"
        }
    }

    // ---------- komutlar ----------

    private fun view(path: String, range: Pair<Int, Int>?): String {
        val f = resolve(path)
        if (!f.exists()) return "The path $path does not exist. Please provide a valid path."
        if (f.isDirectory) {
            val items = f.walkTopDown().maxDepth(2).filter { it != f && !it.name.startsWith(".") }
                .joinToString("\n") { "${sizeOf(it)}\t${virtual(it)}" }
            return "Here're the files and directories up to 2 levels deep in ${virtual(f)}, excluding hidden items:\n" +
                "${sizeOf(f)}\t${virtual(f)}" + if (items.isEmpty()) "" else "\n$items"
        }
        val lines = f.readText().lines()
        val (from, to) = range ?: (1 to lines.size)
        val shown = lines.withIndex().filter { it.index + 1 in from..to }
            .joinToString("\n") { "%6d\t%s".format(it.index + 1, it.value) }
        return "Here's the content of $path with line numbers:\n$shown"
    }

    private fun create(path: String, text: String): String {
        val f = resolve(path)
        require(f != rootPath) { "Bir dosya yolu ver." }
        if (f.exists()) return "Error: File $path already exists"
        checkLimits(f, text.length)
        f.parentFile?.mkdirs()
        f.writeText(text)
        return "File created successfully at: $path"
    }

    private fun strReplace(path: String, old: String, new: String): String {
        val f = existingFile(path) ?: return "Error: The path $path does not exist. Please provide a valid path."
        val text = f.readText()
        val count = if (old.isEmpty()) 0 else text.split(old).size - 1
        if (count == 0) return "No replacement was performed, old_str `$old` did not appear verbatim in $path."
        if (count > 1) return "No replacement was performed. Multiple occurrences of old_str `$old`. Please ensure it is unique"
        val updated = text.replace(old, new)
        checkLimits(f, updated.length)
        f.writeText(updated)
        return "The memory file has been edited."
    }

    private fun insert(path: String, line: Int, insertText: String): String {
        val f = existingFile(path) ?: return "Error: The path $path does not exist"
        val lines = f.readText().lines().toMutableList()
        if (line < 0 || line > lines.size) return "Error: Invalid `insert_line` parameter: $line. It should be within the range of lines of the file: [0, ${lines.size}]"
        lines.add(line, insertText.trimEnd('\n'))
        val updated = lines.joinToString("\n")
        checkLimits(f, updated.length)
        f.writeText(updated)
        return "The file $path has been edited."
    }

    private fun delete(path: String): String {
        val f = resolve(path)
        require(f != rootPath) { "Hafıza klasörünün kendisi silinemez." }
        if (!f.exists()) return "Error: The path $path does not exist"
        f.deleteRecursively()
        return "Successfully deleted $path"
    }

    private fun rename(old: String, new: String): String {
        val from = resolve(old)
        val to = resolve(new)
        require(from != rootPath && to != rootPath) { "Hafıza klasörünün kendisi taşınamaz." }
        if (!from.exists()) return "Error: The path $old does not exist"
        if (to.exists()) return "Error: The destination $new already exists"
        to.parentFile?.mkdirs()
        if (!from.renameTo(to)) return "Error: Could not rename $old"
        return "Successfully renamed $old to $new"
    }

    // ---------- yardımcılar ----------

    private fun existingFile(path: String): File? = resolve(path).takeIf { it.isFile }

    /** "/memories/x.md" -> gerçek dosya. '..' ve klasör dışına çıkan yollar reddedilir. */
    private fun resolve(path: String): File {
        val p = path.trim()
        require(p == "/memories" || p.startsWith("/memories/")) { "Yol /memories ile başlamalı: $path" }
        require(p.split('/').none { it == ".." } && '\u0000' !in p && '\\' !in p) { "Geçersiz yol: $path" }
        val f = File(root, p.removePrefix("/memories").trimStart('/')).canonicalFile
        require(f == rootPath || f.path.startsWith(rootPath.path + File.separator)) { "Hafıza klasörü dışına çıkılamaz: $path" }
        return f
    }

    private fun virtual(f: File): String =
        if (f == rootPath || f == root) "/memories" else "/memories/" + f.relativeTo(rootPath).path.replace(File.separatorChar, '/')

    private fun sizeOf(f: File): String {
        val b = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()
        return if (b < 1024) "${b}B" else "%.1fK".format(b / 1024.0)
    }

    private fun checkLimits(target: File, newChars: Int) {
        require(newChars <= MAX_FILE_CHARS) {
            "Dosya çok uzun ($newChars karakter, sınır $MAX_FILE_CHARS). Eski ve önemsiz satırları silip kısa tut."
        }
        val others = root.walkTopDown().filter { it.isFile && it.canonicalFile != target }.sumOf { it.length() }
        require(others + newChars <= MAX_TOTAL_CHARS) {
            "Hafıza dolu (toplam sınır $MAX_TOTAL_CHARS karakter). Önce eski bilgileri sil ya da kısalt."
        }
    }

    /** Claude'a her görüşmede verilen kısa döküm: dosyaları ayrıca okutmak (sesli sohbette gecikme) gerekmez. */
    fun digest(): String {
        val files = root.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.sortedBy { it.path }.toList()
        if (files.isEmpty()) return ""
        val sb = StringBuilder()
        for (f in files) {
            val text = f.readText().trim()
            if (text.isEmpty()) continue
            if (sb.length + text.length > DIGEST_MAX) break
            sb.append("[${virtual(f)}] ").append(text.replace(Regex("\\s*\n\\s*"), " / ")).append(" ")
        }
        return sb.toString().trim()
    }

    companion object {
        const val DIR = "memories"
        const val MAX_FILE_CHARS = 4_000
        const val MAX_TOTAL_CHARS = 16_000
        private const val DIGEST_MAX = 6_000
        private val LOCK = Any()

        /** Telefondaki hafıza klasörü (ekran ve diğer araçlar için). */
        fun dir(context: Context): File = File(context.applicationContext.filesDir, DIR).apply { mkdirs() }

        /** Hafıza dosyasının sonuna tarihli bir satır ekler (sınırı aşarsa en eski satırları atar). */
        fun appendLine(context: Context, file: String, line: String) = synchronized(LOCK) {
            val f = File(dir(context), file)
            val lines = (if (f.exists()) f.readLines() else emptyList()) + line.replace('\n', ' ').trim()
            var kept = lines.filter { it.isNotBlank() }
            while (kept.size > 1 && kept.sumOf { it.length + 1 } > MAX_FILE_CHARS) kept = kept.drop(1)
            f.writeText(kept.joinToString("\n") + "\n")
        }
    }
}
