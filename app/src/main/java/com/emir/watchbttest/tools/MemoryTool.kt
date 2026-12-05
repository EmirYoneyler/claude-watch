package com.emir.watchbttest.tools

import org.json.JSONObject
import java.io.File

/**
 * Claude API'nin hazır "memory" aracı (tip: memory_20250818, ad: memory; beta başlığı gerekmez).
 * Claude "/memories" altındaki dosyaları görür, yazar, düzenler; biz de bunları telefonda
 * [root] klasöründe (uygulamanın filesDir/memories) tutarız.
 *
 * Güvenlik: bütün yollar "/memories" ile başlamalı; ".." , "\", "%" (kodlanmış kaçışlar), gizli dosya
 * adları ve klasör dışına çıkan (symlink dahil) yollar reddedilir. Boyut sınırları bağlamın şişmesini önler.
 * Android'e bağımlı değildir; testler geçici klasörle çalışır.
 */
class MemoryTool(private val root: File, private val journal: ActionJournal? = null) : AssistantTool {

    override val name = "memory"
    override val description = "Kalıcı hafıza (Anthropic'in hazır memory aracı)."
    override val inputSchema: JSONObject = JSONObject()

    /** Anthropic'in hazır aracı: şema yok, sadece tip ve ad. */
    override fun definition(): JSONObject = JSONObject().put("type", "memory_20250818").put("name", "memory")

    override fun run(input: JSONObject): String = synchronized(LOCK) {
        try {
            root.mkdirs()
            val command = input.optString("command")
            // Değiştiren komutlardan önce dokunulacak dosyaların eski hâli alınır (geri alma için)
            val keys = if (journal != null) touched(command, input) else emptyList()
            // Kurallar dosyasını yalnızca Emir onaylar (uygulama sayfası / kural_karari); Claude'un memory aracı değiştiremez
            if (touched(command, input).any { it.trim().substringAfterLast('/') == "kurallar.md" }) {
                return@synchronized "Error: kurallar.md bu araçla değiştirilemez; kurallar yalnızca Emir'in onayıyla değişir."
            }
            val before = if (keys.isEmpty()) null else snapshot(keys)
            val result = when (command) {
                "view" -> view(input.optString("path"), input.optJSONArray("view_range")?.let { it.optInt(0) to it.optInt(1, -1) })
                "create" -> create(input.optString("path"), input.optString("file_text"))
                "str_replace" -> strReplace(input.optString("path"), input.optString("old_str"), input.optString("new_str"))
                "insert" -> insert(input.optString("path"), input.optInt("insert_line", -1), input.optString("insert_text"))
                "delete" -> delete(input.optString("path"))
                "rename" -> rename(input.optString("old_path"), input.optString("new_path"))
                else -> "Error: unknown command ${input.optString("command")}"
            }
            if (before != null && journal != null) {
                val after = snapshot(before.keys().asSequence().toList().plus(keys).distinct())
                // Gerçekten bir şey değiştiyse kaydet
                if (before.toString() != after.toString()) {
                    val names = keys.joinToString(", ") { it.substringAfterLast('/') }
                    journal.record(name, "Not dosyası ${commandText(command)}: $names", JSONObject().put("command", command).put("files", before))
                }
            }
            result
        } catch (e: PathException) {
            "Error: ${e.message}"
        }
    }

    /** Aracın geri alması: kayıttaki dosyaları eski hâline getirir (yoktuysa siler). */
    override fun undo(entry: ActionJournal.Entry): UndoResult = synchronized(LOCK) {
        val files = entry.data.optJSONObject("files") ?: return UndoResult(false, "Kayıtta eski hâl yok.")
        try {
            root.mkdirs()
            val paths = files.keys().asSequence().toList()
            // Önce sonradan oluşan yolları sil (yeniden adlandırmanın yeni adı), sonra eski içerikleri yaz
            paths.filter { files.isNull(it) }.forEach { resolve(it).takeIf { f -> f.exists() }?.deleteRecursively() }
            paths.filterNot { files.isNull(it) }.forEach { path ->
                val f = resolve(path, forWrite = true)
                f.parentFile?.mkdirs()
                f.writeText(files.getString(path))
            }
            UndoResult(true, "Not dosyaları eski hâline döndü.")
        } catch (e: PathException) {
            UndoResult(false, "Geri alınamadı: ${e.message}")
        }
    }

    /** Komutun değiştirebileceği sanal yollar (okuma komutlarında boş). */
    private fun touched(command: String, input: JSONObject): List<String> = when (command) {
        "create", "str_replace", "insert", "delete" -> listOf(input.optString("path"))
        "rename" -> listOf(input.optString("old_path"), input.optString("new_path"))
        else -> emptyList()
    }

    /** Yol -> dosya metni (yoksa null). Klasör verilirse içindeki dosyalar dahil edilir. Geçersiz yollar atlanır. */
    private fun snapshot(paths: List<String>): JSONObject {
        val out = JSONObject()
        for (p in paths) {
            try {
                val f = resolve(p)
                when {
                    f.isFile -> if (!out.has(virtual(f))) out.put(virtual(f), f.readText())
                    f.isDirectory -> f.walkTopDown().filter { it.isFile }.forEach { out.put(virtual(it), it.readText()) }
                    else -> if (!out.has(p.trim())) out.put(p.trim(), JSONObject.NULL)
                }
            } catch (e: PathException) {
                // geçersiz yol: komut zaten hata verir, kaydı etkilemez
            }
        }
        return out
    }

    private fun commandText(c: String) = when (c) {
        "create" -> "yazıldı"
        "str_replace", "insert" -> "düzenlendi"
        "delete" -> "silindi"
        "rename" -> "yeniden adlandırıldı"
        else -> "değişti"
    }

    // ---------- Dışarıdan (arayüz ve IdeaTools) kullanılan yardımcılar ----------

    /** Hafızadaki dosyalar: sanal yol ("/memories/x.md") ve bayt boyutu, yola göre sıralı. */
    fun listFiles(): List<Pair<String, Long>> = synchronized(LOCK) {
        root.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }
            .map { virtual(it) to it.length() }.sortedBy { it.first }.toList()
    }

    fun readFile(virtualPath: String): String? = synchronized(LOCK) {
        try { resolve(virtualPath).takeIf { it.isFile }?.readText() } catch (e: PathException) { null }
    }

    fun deleteFile(virtualPath: String): Boolean = synchronized(LOCK) {
        val ok = try { resolve(virtualPath).takeIf { it.isFile }?.delete() ?: false } catch (e: PathException) { false }
        // Silinen not günlükte eski hâliyle yaşamasın
        if (ok) journal?.purge(name) { virtualPath in it.data.optJSONObject("files")?.keys()?.asSequence().orEmpty() }
        ok
    }

    fun deleteAll(): Int = synchronized(LOCK) {
        journal?.purge(name)
        val n = fileCount()
        root.listFiles()?.forEach { it.deleteRecursively() }
        root.mkdirs()
        n
    }

    /** Dosyanın sonuna bir satır ekler (sınırlar geçerli). Başarıysa true. */
    fun appendLine(virtualPath: String, line: String): Boolean = synchronized(LOCK) {
        try {
            root.mkdirs()
            val f = resolve(virtualPath, forWrite = true)
            val old = if (f.isFile) f.readText() else ""
            var text = old + (if (old.isNotEmpty() && !old.endsWith("\n")) "\n" else "") + line.trim() + "\n"
            // Dosya dolarsa en eski satırları at: yeni geri bildirim hep sığsın
            while (text.length > MAX_FILE_CHARS && text.contains('\n')) text = text.substringAfter('\n')
            if (!fitsTotal(f, text)) return false
            f.parentFile?.mkdirs()
            f.writeText(text)
            true
        } catch (e: PathException) {
            false
        }
    }

    /**
     * Paylaş menüsünden gelen içeriği /memories/saved/<tarih>-<kısa-ad>.md olarak yazar (yol güvenli,
     * boyut sınırlı). Başarıysa sanal yolu, dolu/hatalıysa null döner. Görsel saklanmaz; link içeriği çekilmez.
     */
    fun saveShared(source: String, text: String, nowMillis: Long = System.currentTimeMillis()): String? = synchronized(LOCK) {
        try {
            root.mkdirs()
            val raw = text.trim()
            if (raw.isEmpty()) return null
            val body = raw.take(MAX_SHARED_CHARS)
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            val date = fmt.format(java.util.Date(nowMillis))
            val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(nowMillis))
            val slug = slugOf(body)
            var path = "$ROOT_NAME/$SAVED_DIR/$date-$slug.md"
            var n = 2
            while (resolve(path, forWrite = true).exists()) path = "$ROOT_NAME/$SAVED_DIR/$date-$slug-${n++}.md"
            val url = Regex("https?://\\S+").find(body)?.value
            val srcClean = source.replace(Regex("[\\r\\n\\p{Cntrl}]"), " ").trim().take(80).ifEmpty { "bilinmiyor" }
            val content = buildString {
                append("# ").append(body.lineSequence().first().take(80)).append('\n')
                append("- kaynak: ").append(srcClean).append('\n')
                append("- zaman: ").append(time).append('\n')
                if (url != null) append("- url: ").append(url).append('\n')
                append("\n").append(body).append('\n')
            }
            val f = resolve(path, forWrite = true)
            if (limitError(f, content) != null) return null
            f.parentFile?.mkdirs()
            f.writeText(content)
            path
        } catch (e: PathException) {
            null
        }
    }

    /** Dosya adı için kısa, güvenli ad (harf/rakam/tire). */
    private fun slugOf(text: String): String {
        val first = text.lineSequence().first()
            .replace(Regex("https?://"), "")
            .lowercase(java.util.Locale.ROOT)
            .map { c -> if (c in 'a'..'z' || c in '0'..'9') c else if (c in "çğıöşü") "cgiosu"["çğıöşü".indexOf(c)] else '-' }
            .joinToString("")
            .replace(Regex("-+"), "-").trim('-').take(30).trim('-')
        return first.ifEmpty { "not" }
    }

    // ---------- Komutlar ----------

    private fun view(path: String, range: Pair<Int, Int>?): String {
        val f = resolve(path)
        if (!f.exists()) return "The path $path does not exist. Please provide a valid path."
        if (f.isDirectory) {
            val lines = mutableListOf("${human(dirSize(f))}\t${virtual(f)}")
            f.listFiles()?.filter { !it.name.startsWith(".") }?.sortedBy { it.name }?.forEach { c ->
                lines += "${human(if (c.isDirectory) dirSize(c) else c.length())}\t${virtual(c)}"
                if (c.isDirectory) c.listFiles()?.filter { !it.name.startsWith(".") }?.sortedBy { it.name }
                    ?.forEach { g -> lines += "${human(if (g.isDirectory) dirSize(g) else g.length())}\t${virtual(g)}" }
            }
            return "Here're the files and directories up to 2 levels deep in ${virtual(f)}, excluding hidden items and node_modules:\n" +
                lines.joinToString("\n")
        }
        val all = f.readText().split("\n").let { if (it.size > 1 && it.last().isEmpty()) it.dropLast(1) else it }
        val from = (range?.first ?: 1).coerceAtLeast(1)
        val to = range?.second?.takeIf { it > 0 }?.coerceAtMost(all.size) ?: all.size
        val sb = StringBuilder("Here's the content of ${virtual(f)} with line numbers:\n")
        var cut = false
        for (i in from..to) {
            val line = "%6d\t%s\n".format(i, all.getOrElse(i - 1) { "" })
            if (sb.length + line.length > MAX_VIEW_CHARS) { cut = true; break }
            sb.append(line)
        }
        if (cut) sb.append("(Output truncated; use view_range to read the rest.)")
        return sb.toString().trimEnd('\n')
    }

    private fun create(path: String, text: String): String {
        val f = resolve(path, forWrite = true)
        if (f.isDirectory) return "Error: $path is a directory"
        limitError(f, text)?.let { return it }
        f.parentFile?.mkdirs()
        f.writeText(text)
        return "File created successfully at: $path"
    }

    private fun strReplace(path: String, old: String, new: String): String {
        val f = resolve(path, forWrite = true)
        if (!f.isFile) return "Error: The path $path does not exist. Please provide a valid path."
        if (old.isEmpty()) return "No replacement was performed, old_str must not be empty."
        val content = f.readText()
        val first = content.indexOf(old)
        if (first < 0) return "No replacement was performed, old_str `$old` did not appear verbatim in $path."
        if (content.indexOf(old, first + 1) >= 0) {
            val lines = Regex(Regex.escape(old)).findAll(content).map { content.substring(0, it.range.first).count { c -> c == '\n' } + 1 }
            return "No replacement was performed. Multiple occurrences of old_str `$old` in lines: ${lines.joinToString(", ")}. Please ensure it is unique"
        }
        val updated = content.replaceRange(first, first + old.length, new)
        limitError(f, updated)?.let { return it }
        f.writeText(updated)
        val line = updated.substring(0, first).count { it == '\n' }
        val snippet = updated.split("\n").withIndex().drop((line - 2).coerceAtLeast(0)).take(6)
            .joinToString("\n") { "%6d\t%s".format(it.index + 1, it.value) }
        return "The memory file has been edited.\n$snippet"
    }

    private fun insert(path: String, line: Int, text: String): String {
        val f = resolve(path, forWrite = true)
        if (!f.isFile) return "Error: The path $path does not exist"
        val lines = f.readText().split("\n").toMutableList()
        if (lines.size > 1 && lines.last().isEmpty()) lines.removeAt(lines.lastIndex)
        if (line < 0 || line > lines.size) {
            return "Error: Invalid `insert_line` parameter: $line. It should be within the range of lines of the file: [0, ${lines.size}]"
        }
        lines.add(line, text.trimEnd('\n'))
        val updated = lines.joinToString("\n") + "\n"
        limitError(f, updated)?.let { return it }
        f.writeText(updated)
        return "The file $path has been edited."
    }

    private fun delete(path: String): String {
        val f = resolve(path)
        if (f == rootCanonical()) return "Error: The /memories directory itself cannot be deleted"
        if (!f.exists()) return "Error: The path $path does not exist"
        f.deleteRecursively()
        return "Successfully deleted $path"
    }

    private fun rename(oldPath: String, newPath: String): String {
        val from = resolve(oldPath)
        val to = resolve(newPath, forWrite = true)
        if (from == rootCanonical()) return "Error: The /memories directory itself cannot be renamed"
        if (!from.exists()) return "Error: The path $oldPath does not exist"
        if (to.exists()) return "Error: The destination $newPath already exists"
        to.parentFile?.mkdirs()
        return if (from.renameTo(to)) "Successfully renamed $oldPath to $newPath" else "Error: could not rename $oldPath"
    }

    // ---------- Yol güvenliği ve sınırlar ----------

    private class PathException(message: String) : Exception(message)

    private fun rootCanonical(): File = root.canonicalFile

    /** Sanal yolu ("/memories/...") gerçek dosyaya çevirir; klasör dışına çıkan her şeyi reddeder. */
    private fun resolve(path: String, forWrite: Boolean = false): File {
        val p = path.trim()
        if (p.any { it == '\u0000' || it == '\\' || it == '%' || it.isISOControl() }) {
            throw PathException("The path $path is not allowed")
        }
        if (p != ROOT_NAME && !p.startsWith("$ROOT_NAME/")) {
            throw PathException("The path $path is outside $ROOT_NAME. Only paths under $ROOT_NAME are allowed")
        }
        val segments = p.removePrefix(ROOT_NAME).split("/").filter { it.isNotEmpty() }
        if (p.endsWith("//") || p.contains("//")) throw PathException("The path $path is not allowed")
        if (segments.any { it == "." || it == ".." || it.startsWith(".") }) {
            throw PathException("The path $path is not allowed (no '.', '..' or hidden names)")
        }
        if (segments.size > MAX_DEPTH) throw PathException("The path $path is too deep (max $MAX_DEPTH levels)")
        val file = segments.fold(rootCanonical()) { dir, s -> File(dir, s) }.canonicalFile
        val base = rootCanonical()
        if (file != base && !file.path.startsWith(base.path + File.separator)) {
            throw PathException("The path $path is outside $ROOT_NAME")
        }
        if (forWrite) {
            if (segments.isEmpty()) throw PathException("The $ROOT_NAME directory itself cannot be written")
            if (segments.last().length > MAX_NAME) throw PathException("The file name is too long")
            if (!segments.last().let { it.endsWith(".md") || it.endsWith(".txt") }) {
                throw PathException("Only plain text files (.md or .txt) are allowed: $path")
            }
        }
        return file
    }

    private fun virtual(f: File): String {
        val rel = f.canonicalFile.relativeTo(rootCanonical()).path.replace(File.separatorChar, '/')
        return if (rel.isEmpty()) ROOT_NAME else "$ROOT_NAME/$rel"
    }

    private fun dirSize(d: File): Long = d.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun totalBytes(): Long = dirSize(root)

    private fun fileCount(): Int = root.walkTopDown().count { it.isFile }

    private fun fitsTotal(target: File, newText: String): Boolean {
        val oldSize = if (target.isFile) target.length() else 0L
        val newFile = if (target.isFile) 0 else 1
        return totalBytes() - oldSize + newText.toByteArray().size <= MAX_TOTAL_BYTES && fileCount() + newFile <= MAX_FILES
    }

    private fun limitError(target: File, newText: String): String? {
        if (newText.length > MAX_FILE_CHARS) {
            return "Error: file too large (${newText.length} characters, limit $MAX_FILE_CHARS). Keep notes short; split or trim old content."
        }
        if (!target.isFile && fileCount() >= MAX_FILES) {
            return "Error: too many memory files (limit $MAX_FILES). Delete or merge old files first."
        }
        if (!fitsTotal(target, newText)) {
            return "Error: memory is full (limit ${MAX_TOTAL_BYTES / 1000} KB in total). Delete or shorten old notes first."
        }
        return null
    }

    private fun human(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> "%.1fM".format(bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> "%.1fK".format(bytes / 1024.0)
        else -> "${bytes}B"
    }

    companion object {
        const val ROOT_NAME = "/memories"
        const val MAX_FILE_CHARS = 6_000
        const val MAX_TOTAL_BYTES = 60_000L
        const val MAX_FILES = 40
        const val MAX_SHARED_CHARS = 2_000
        const val SAVED_DIR = "saved"
        private const val MAX_VIEW_CHARS = 16_000
        private const val MAX_DEPTH = 3
        private const val MAX_NAME = 80
        private val LOCK = Any()

        /** Fikir tepkilerinin yazıldığı dosya. */
        const val IDEA_FEEDBACK_PATH = "$ROOT_NAME/fikir-geri-bildirim.md"

        @Volatile
        var shared: MemoryTool? = null
            private set

        /** Uygulama klasöründeki (filesDir/memories) ortak örnek. */
        fun init(context: android.content.Context): MemoryTool =
            shared ?: synchronized(LOCK) {
                shared ?: MemoryTool(File(context.applicationContext.filesDir, "memories"), ActionJournal.init(context)).also { shared = it }
            }
    }
}
