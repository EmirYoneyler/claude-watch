package com.emir.watchbttest

import android.content.Context
import android.content.SharedPreferences
import com.emir.watchbttest.ideas.IdeaInbox
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Kısa hafıza: her görüşme bitince 1-3 maddelik özet saklanır; Emir'in "bunu hatırla" dediği kalıcı
 * bilgiler ayrıca tutulur. Her yeni görüşmede bunlar ve arka plan işlerinin son durumu Claude'a verilir.
 * Hepsi sadece telefonda durur.
 */
object Memory {

    private const val MAX_NOTES = 25
    private const val MAX_FACTS = 40
    private const val MAX_LEARNED = 30
    private const val MAX_LESSONS = 30
    private lateinit var prefs: SharedPreferences
    private lateinit var appCtx: Context
    private val fmt = SimpleDateFormat("d MMM HH:mm", Locale("tr", "TR"))
    private val ready get() = ::prefs.isInitialized

    fun init(context: Context) {
        appCtx = context.applicationContext
        if (ready) return
        prefs = context.applicationContext.getSharedPreferences("claude_memory", Context.MODE_PRIVATE)
        Dream.init(context)
        Conversations.init(context)
    }

    // ---------- Kalıcı bilgiler ----------

    fun facts(): List<String> = list("facts")

    fun remember(fact: String) = synchronized(this) {
        val f = fact.trim()
        if (f.isEmpty() || facts().any { it.equals(f, ignoreCase = true) }) return@synchronized
        save("facts", (facts() + f).takeLast(MAX_FACTS))
        setMeta(f, System.currentTimeMillis(), System.currentTimeMillis())
    }

    /** İçinde [text] geçen bilgileri siler; silinen sayısını döndürür. */
    fun forget(text: String): Int = synchronized(this) {
        val t = text.lowercase().trim()
        val before = facts()
        val after = before.filterNot { it.lowercase().contains(t) }
        save("facts", after)
        before.size - after.size
    }

    // ---------- Öğrendiklerim (anlatılan işler) ----------

    /** Sesli turla anlatılan bir işi "öğrendiklerim" listesine yazar (aynı iş tekrar yazılmaz). */
    fun learn(item: String) = synchronized(this) {
        val t = item.trim()
        if (!ready || t.isEmpty()) return@synchronized
        val key = t.substringBefore(':')
        if (list("learned").any { it.substringAfter("] ").substringBefore(':') == key }) return@synchronized
        save("learned", (list("learned") + "[${dayFmt.format(Date())}] $t").takeLast(MAX_LEARNED))
    }

    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    // ---------- Devredilen işlerden dersler ----------

    /** Bir devredilen işin "neden böyle yazıldı" sorusu, Emir'in cevabı ve çıkan ders. */
    fun addLesson(job: String, question: String, answer: String, lesson: String) = synchronized(this) {
        if (!ready) return@synchronized
        val o = JSONObject().put("t", System.currentTimeMillis()).put("job", job.take(80))
            .put("q", question.take(300)).put("a", answer.take(400)).put("l", lesson.take(300))
        val arr = JSONArray(prefs.getString("lessons", "[]"))
        val all = List(arr.length()) { arr.getJSONObject(it) } + o
        prefs.edit().putString("lessons", JSONArray(all.takeLast(MAX_LESSONS)).toString()).apply()
    }

    /** Dersler, eskiden yeniye. */
    @Synchronized
    fun lessons(): List<JSONObject> {
        if (!ready) return emptyList()
        val arr = JSONArray(prefs.getString("lessons", "[]"))
        return List(arr.length()) { arr.getJSONObject(it) }
    }

    @Synchronized
    fun removeLesson(time: Long) {
        if (!ready) return
        prefs.edit().putString("lessons", JSONArray(lessons().filter { it.optLong("t") != time }).toString()).apply()
    }

    /** Bir haftadan eski, henüz tekrar sorulmamış bir madde varsa tekrar sorusu için verir. */
    private fun dueReview(): String? {
        val limit = System.currentTimeMillis() - 7 * 86_400_000L
        val last = prefs.getLong("review_at", 0)
        if (last > System.currentTimeMillis() - 7 * 86_400_000L) return null
        return list("learned").firstOrNull {
            val d = try { dayFmt.parse(it.substring(1, 11))?.time ?: Long.MAX_VALUE } catch (e: Exception) { Long.MAX_VALUE }
            d < limit
        }
    }

    /** Tekrar sorusu sorulduktan sonra çağrılır; bir hafta bir daha sorulmaz. */
    fun reviewAsked() = prefs.edit().putLong("review_at", System.currentTimeMillis()).apply()

    // ---------- Görüşme özetleri ----------

    private fun notes(): List<String> = list("notes")

    /** Görüşme bittikten sonra arka planda özet çıkarır (ucuz modelle). */
    fun summarizeAsync(history: List<JSONObject>, claude: ClaudeClient, source: String = "sesli") {
        if (!ready || history.size < 2) return
        Conversations.save(source, history) // "Görüşme geçmişi" sayfası için
        val transcript = history.joinToString("\n") {
            val who = if (it.optString("role") == "user") "Emir" else "Claude"
            val text = it.optString("content")
                .replace(Regex("\\[(Fikir Avcısı|Görev çözücü|Asistan)[^\\]]*\\][\\s\\S]*"), "(sistem: arama nedeni notu)")
            "$who: ${text.take(800)}"
        }.take(8000)
        Dream.logTranscript(source, transcript) // gece turu için günün dökümü (filesDir)
        thread(name = "memory-summary") {
            try {
                val sum = claude.complete(
                    Config.MEMORY_MODEL,
                    "Bir telefon görüşmesinin dökümünü 1-3 kısa Türkçe maddede özetle: ne konuşuldu, ne karar verildi, " +
                        "ne yapıldı ya da başlatıldı (iş adı, repo, issue/PR numarası varsa yaz). Selamlaşma ve önemsiz " +
                        "şeyleri yazma. Sadece maddeleri '- ' ile yaz, başka hiçbir şey yazma. Konuşmada önemli bir şey " +
                        "yoksa sadece '-' yaz.",
                    transcript
                ).lines().map { it.trim().removePrefix("-").trim() }.filter { it.length > 2 }.take(3)
                if (sum.isNotEmpty()) synchronized(this) {
                    save("notes", (notes() + "[${fmt.format(Date())}] ${sum.joinToString(" · ")}").takeLast(MAX_NOTES))
                }
            } catch (e: Exception) {
                AppLog.log("Görüşme özeti çıkarılamadı: ${e.message}")
            }
        }
    }

    // ---------- Claude'a verilen bağlam ----------

    fun context(): String {
        if (!ready) return ""
        val sb = StringBuilder()
        val f = facts()
        if (f.isNotEmpty()) sb.append("Emir hakkında kalıcı notların: ").append(f.joinToString("; ")).append(". ")
        val n = notes().takeLast(8)
        if (n.isNotEmpty()) sb.append("Önceki görüşmelerinizden notlar (eskiden yeniye): ").append(n.joinToString(" | ")).append(". ")
        // Bir önceki görüşme yakın zamandaysa tam metni: Emir "az önce şunu demiştin" dediğinde notlardaki
        // kısa özet yetmiyor, Claude kendi önerisini hatırlamayıp inkâr ediyordu.
        Conversations.list().firstOrNull()?.let { last ->
            val ago = System.currentTimeMillis() - last.optLong("t")
            if (ago in 0..(3 * 3_600_000L)) {
                val m = last.optJSONArray("msgs")
                if (m != null && m.length() > 0) {
                    val body = (0 until m.length()).joinToString(" / ") {
                        val x = m.getJSONObject(it)
                        (if (x.optBoolean("u")) "Emir: " else "Sen: ") + x.optString("text")
                    }
                    sb.append("BİR ÖNCEKİ GÖRÜŞME (${ago / 60_000} dk önce bitti, tam metin; Emir ona atıf yaparsa buradan cevap ver): ")
                        .append(if (body.length > 3000) "…" + body.takeLast(3000) else body).append(". ")
                }
            }
        }
        com.emir.watchbttest.files.AttachedFileStore.get(appCtx).list().take(5).takeIf { it.isNotEmpty() }?.let { fl ->
            sb.append("Emir'in Jarvis'e eklediği dosyalar (içeriği için eklenen_dosya aracını çağır): ")
                .append(fl.joinToString(", ") { it.name.replace(Regex("[\\r\\n]"), " ") }).append(". ")
        }
        sb.append("Daha eski görüşmelerde ne konuşulduğu sorulursa past_conversation aracıyla tam metne bak; " +
            "notlarında bulamadın diye bir şeyi söylemediğini iddia etme. ")
        val jobs = IdeaInbox.prs().takeLast(5)
        if (jobs.isNotEmpty()) {
            sb.append("Arka planda yaptığın son işler: ").append(jobs.joinToString(" | ") {
                "${it.optString("created_at").take(16).replace('T', ' ')} '${it.optString("title")}' " +
                    "(${it.optString("repo").ifBlank { "rapor" }}, durum ${it.optString("status")}" +
                    (if (it.optInt("pr_number") > 0) ", PR #${it.optInt("pr_number")}" else "") +
                    (if (it.optBoolean("merged")) ", birleştirildi" else "") + ")"
            }).append(". ")
        }
        val ideas = IdeaInbox.ideas().takeLast(3)
        if (ideas.isNotEmpty()) {
            sb.append("Son fikirler: ").append(ideas.joinToString(" | ") {
                "${it.optString("repo").substringAfter('/')}: ${it.optString("title")} (puan ${it.optDouble("score")}, ${it.optString("status")}" +
                    (if (it.has("issue_url")) ", issue açıldı" else "") + ")"
            }).append(". ")
        }
        val learned = list("learned").takeLast(5)
        if (learned.isNotEmpty()) {
            sb.append("Emir'e anlatılan işler (öğrendiklerim): ").append(learned.joinToString(" | ")).append(". ")
            dueReview()?.let {
                sb.append("Görüşmenin uygun bir yerinde bir kez haftalık tekrar sorusu sor: '$it' işiyle ilgili tek soru; " +
                    "sorduktan sonra mark_review_asked aracını çağır. ")
            }
        }
        val lessons = lessons().takeLast(3)
        if (lessons.isNotEmpty()) {
            sb.append("Devrettiği işlerden çıkardığınız dersler: ").append(lessons.joinToString(" | ") { it.optString("l") }).append(". ")
        }
        IdeaInbox.lastMissedNote()?.let { sb.append("Cevapsız arama: ").append(it).append(". ") }
        CallLog.contextNote()?.let { sb.append(it).append(". ") }
        Dream.takeMorningNote()?.let {
            sb.append("SABAH ONAYI (görüşmenin başında, selamdan sonra bir kez söyle): gece hafızayı gözden geçirdin. ")
                .append("Kısaca 'Dün şunları öğrendim: ...' diye aktar ve 'doğru mu?' diye sor. Maddeler: ").append(it)
                .append(" Emir bir maddeye 'yanlış' derse remember / forget araçlarıyla düzelt; gece yapılan değişikliklerin hepsini geri almak isterse undo_dream aracını çağır. ")
        }
        if (sb.isEmpty()) return ""
        return "HAFIZA (Emir sorarsa ya da konu açılırsa kullan; kendiliğinden sayıp dökme): $sb"
    }

    // ---------- Gece turu (Dream.kt) için erişim ----------

    /** Bilgi + oluşturulma/son kullanım tarihi (ms). Tarihi olmayan eski kayıtlar şimdiye göre damgalanır. */
    class Entry(val text: String, val created: Long, val lastUsed: Long)

    @Synchronized
    fun factEntries(): List<Entry> {
        val meta = meta()
        val now = System.currentTimeMillis()
        var changed = false
        val out = facts().map { f ->
            val m = meta.optJSONObject(f)
            if (m == null) { meta.put(f, JSONObject().put("c", now).put("u", now)); changed = true }
            Entry(f, m?.optLong("c", now) ?: now, m?.optLong("u", now) ?: now)
        }
        if (changed) prefs.edit().putString("fact_meta", meta.toString()).apply()
        return out
    }

    @Synchronized fun noteList(): List<String> = notes()

    /** Claude'un Emir'e anlattığı işler ("öğrendiklerim"), eskiden yeniye. */
    @Synchronized fun learnedList(): List<String> = if (ready) list("learned") else emptyList()

    /** Gece turunun ya da geri almanın sonucu: listeleri toptan yazar (silinen bilgilerin tarihleri de temizlenir). */
    @Synchronized
    fun replaceAll(newFacts: List<String>, newNotes: List<String>) {
        save("facts", newFacts)
        save("notes", newNotes)
        val meta = meta()
        val drop = meta.keys().asSequence().filter { it !in newFacts }.toList()
        drop.forEach { meta.remove(it) }
        prefs.edit().putString("fact_meta", meta.toString()).apply()
    }

    @Synchronized
    fun setMeta(fact: String, created: Long, lastUsed: Long) {
        if (!ready) return
        val meta = meta()
        meta.put(fact, JSONObject().put("c", created).put("u", lastUsed))
        prefs.edit().putString("fact_meta", meta.toString()).apply()
    }

    @Synchronized
    fun touch(fact: String) {
        val old = meta().optJSONObject(fact)
        setMeta(fact, old?.optLong("c") ?: System.currentTimeMillis(), System.currentTimeMillis())
    }

    private fun meta(): JSONObject = try { JSONObject(prefs.getString("fact_meta", "{}")) } catch (e: Exception) { JSONObject() }

    // ---------- yardımcılar ----------

    private fun list(key: String): List<String> {
        if (!ready) return emptyList()
        val arr = JSONArray(prefs.getString(key, "[]"))
        return List(arr.length()) { arr.getString(it) }
    }

    private fun save(key: String, items: List<String>) = prefs.edit().putString(key, JSONArray(items).toString()).apply()
}
