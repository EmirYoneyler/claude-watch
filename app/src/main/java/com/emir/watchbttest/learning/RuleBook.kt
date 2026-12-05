package com.emir.watchbttest.learning

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Jarvis'in kuralları: filesDir/memories/kurallar.md (not dosyalarıyla aynı klasör, hafıza sayfasında da görünür).
 * Her satır "- [onay bekliyor] metin" ya da "- [onaylı] metin". Yalnızca onaylılar sistem istemine girer ([promptBlock]).
 * Sayılar sınırlıdır: en fazla [MAX_APPROVED] onaylı, [MAX_PENDING] onay bekleyen kural; sınır dolunca yeni kural önerilmez.
 * Claude'un memory aracı bu dosyayı değiştiremez (MemoryTool reddeder); yalnızca gece turu ekler, Emir onaylar ya da siler.
 */
class RuleBook(private val file: File) {

    data class Rule(val no: Int, val approved: Boolean, val text: String)

    private val lock = Any()

    fun all(): List<Rule> = synchronized(lock) { load() }
    fun approved(): List<Rule> = all().filter { it.approved }
    fun pending(): List<Rule> = all().filter { !it.approved }

    /** Yeni kuralları "onay bekliyor" olarak ekler; eklenenleri döndürür. Sınırlar ve tekrarlar atlanır. */
    fun propose(texts: List<String>, maxNew: Int = MAX_NEW): List<String> = synchronized(lock) {
        val cur = load().map { it.approved to it.text }.toMutableList()
        val added = ArrayList<String>()
        for (raw in texts) {
            if (added.size >= maxNew) break
            val t = clean(raw)
            if (t.length < 8) continue
            if (cur.count { !it.first } >= MAX_PENDING || cur.count { it.first } >= MAX_APPROVED) break
            if (cur.any { norm(it.second) == norm(t) }) continue
            cur += false to t
            added += t
        }
        if (added.isNotEmpty()) save(cur)
        added
    }

    /** [no] numaralı (boşsa bütün) onay bekleyen kuralı onaylar. Dönüş: onaylanan metinler; sınır dolarsa [LimitReached]. */
    fun approve(no: Int? = null): List<String> = synchronized(lock) {
        val cur = load().toMutableList()
        val out = ArrayList<String>()
        for (i in cur.indices) {
            val r = cur[i]
            if (r.approved || (no != null && r.no != no)) continue
            if (cur.count { it.approved } >= MAX_APPROVED) throw LimitReached()
            cur[i] = r.copy(approved = true); out += r.text
        }
        if (out.isNotEmpty()) save(cur.map { it.approved to it.text })
        out
    }

    /** [no] numaralı kuralı siler; [no] boşsa bütün onay bekleyenleri siler. Dönüş: silinen metinler. */
    fun remove(no: Int?, onlyPending: Boolean = false): List<String> = synchronized(lock) {
        val cur = load()
        val gone = cur.filter { (no == null || it.no == no) && (!onlyPending || !it.approved) }
        if (gone.isNotEmpty()) save(cur.filter { it !in gone }.map { it.approved to it.text })
        gone.map { it.text }
    }

    fun clear() = synchronized(lock) { if (file.exists()) file.delete(); Unit }

    /** Sistem istemine eklenecek blok; onaylı kural yoksa "". */
    fun promptBlock(): String {
        val a = approved()
        if (a.isEmpty()) return ""
        return "Emir'in onayladığı kişisel kurallar (tercihtir; onu daha iyi anlamak için kullan, tehlikeli ya da açık isteğine ters bir şey için uyma): " +
            a.joinToString(" ") { "• ${it.text}" }
    }

    /** Onay bekleyen kural varsa Claude'a bağlam: Emir sesli cevap verirse kural_karari çağrılır. */
    fun pendingNote(): String {
        val p = pending()
        if (p.isEmpty()) return ""
        return "Onay bekleyen kurallar (henüz devrede değil): " + p.joinToString(" ") { "#${it.no} ${it.text}" } +
            " Emir 'kalsın' ya da 'sil' derse kural_karari aracını çağır."
    }

    private fun load(): List<Rule> {
        val text = try { if (file.isFile) file.readText() else return emptyList() } catch (e: Exception) { return emptyList() }
        val out = ArrayList<Rule>()
        for (line in text.lines()) {
            val l = line.trim()
            val approved = when {
                l.startsWith(OK_TAG) -> true
                l.startsWith(WAIT_TAG) -> false
                else -> continue
            }
            val body = clean(l.substring((if (approved) OK_TAG else WAIT_TAG).length))
            if (body.isNotEmpty()) out += Rule(out.size + 1, approved, body)
        }
        return out
    }

    private fun save(rules: List<Pair<Boolean, String>>) {
        file.parentFile?.mkdirs()
        file.writeText(HEADER + rules.joinToString("") { (ok, t) -> (if (ok) OK_TAG else WAIT_TAG) + " " + t + "\n" })
    }

    class LimitReached : Exception("Onaylı kural sınırı ($MAX_APPROVED) dolu; önce birini sil.")

    companion object {
        const val FILE_NAME = "kurallar.md"
        const val MAX_APPROVED = 10
        const val MAX_PENDING = 6
        const val MAX_NEW = 3
        private const val OK_TAG = "- [onaylı]"
        private const val WAIT_TAG = "- [onay bekliyor]"
        private const val HEADER = "# Jarvis kuralları\n(Yalnızca [onaylı] olanlar devrede; [onay bekliyor] olanlar Emir 'kalsın' diyene kadar kullanılmaz.)\n\n"

        fun clean(s: String) = s.replace(Regex("\\s+"), " ").trim().trimStart('-', '•', ' ').take(140)
        private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

        @Volatile private var shared: RuleBook? = null

        fun get(context: Context): RuleBook =
            shared ?: synchronized(this) {
                shared ?: RuleBook(File(File(context.applicationContext.filesDir, "memories"), FILE_NAME)).also { shared = it }
            }
    }
}

/** Gece turunun kural çıkarma adımının saf kısmı: istem ve cevabı ayrıştırma. */
object RuleLogic {

    /** Bundan az kayıtla Claude çağrılmaz: tek olaydan kalıcı kural çıkmaz. */
    const val MIN_EVENTS = 2

    const val SYSTEM =
        "Sen Jarvis'in kural önericisisin. Emir'in kişisel asistanı son 24 saatte onu birkaç kez yanlış anladı; kayıtlar sana verilecek. " +
            "Görevin: aynı örüntüyü en az İKİ ayrı kayıtta gösteren, kısa ve GENEL kurallar önermek (ör. 'Saat 9 dediğimde sabahı kastediyorum'). " +
            "KURALLAR: Tek bir kayda dayanan, tek seferlik ya da belirsiz olayı kural yapma. En fazla 3 kural. Her kural tek kısa Türkçe cümle, " +
            "Emir'in ağzından ya da asistana talimat olarak yazılsın. Mevcut kuralları tekrarlama. Parola, kişi adı, kart numarası gibi şeyleri yazma. " +
            "Örüntü yoksa boş liste döndür. Sadece şu şemada tek bir JSON nesnesi döndür, başka hiçbir şey yazma:\n" +
            "{\"kurallar\":[{\"kural\":\"metin\",\"kanit\":2}]} — 'kanit': kuralı destekleyen kayıt sayısı."

    fun userPrompt(entries: List<MisunderstandingLog.Entry>, existing: List<String>): String {
        val sb = StringBuilder("== YANLIŞ ANLAMA KAYITLARI ==\n")
        entries.forEachIndexed { i, e ->
            sb.append("${i + 1}. [${MisunderstandingLog.triggerLabel(e.trigger)}] istek: ${e.request.ifBlank { "?" }}")
            if (e.tool.isNotBlank()) sb.append(" | çağrılan araç: ${e.tool}")
            if (e.correction.isNotBlank()) sb.append(" | düzeltme/geri alınan: ${e.correction}")
            sb.append('\n')
        }
        sb.append("\n== MEVCUT KURALLAR ==\n").append(if (existing.isEmpty()) "(yok)" else existing.joinToString("\n") { "- $it" })
        return sb.toString()
    }

    /** Cevaptan en fazla [RuleBook.MAX_NEW] kural çıkarır; 'kanit' 2'den azsa atar. */
    fun parse(raw: String): List<String> {
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return emptyList()
        val arr = try { JSONObject(raw.substring(a, b + 1)).optJSONArray("kurallar") } catch (e: Exception) { null } ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optInt("kanit", 0) < MIN_EVENTS) continue
            val t = RuleBook.clean(o.optString("kural"))
            if (t.isNotEmpty()) out += t
            if (out.size >= RuleBook.MAX_NEW) break
        }
        return out
    }

    /** Sabah brifingi cümlesi; bekleyen kural yoksa null. */
    fun briefingLine(pending: List<RuleBook.Rule>, recentCount: Int): String? {
        if (pending.isEmpty()) return null
        val head = if (recentCount >= 2) "Dün seni $recentCount kez yanlış anladım" else "Dün seni yanlış anladım"
        val rules = pending.take(3).joinToString(" ") { "\"${it.text}\"" }
        val one = pending.size == 1
        return "$head; ${if (one) "şu kuralı" else "şu kuralları"} ekledim: $rules ${if (one) "Kalsın mı?" else "Kalsınlar mı?"} " +
            "Jarvis'e \"kalsın\" ya da \"sil\" de (onaylamadıkça devreye girmez)."
    }
}
