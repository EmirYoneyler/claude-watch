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
    private lateinit var prefs: SharedPreferences
    private val fmt = SimpleDateFormat("d MMM HH:mm", Locale("tr", "TR"))
    private val ready get() = ::prefs.isInitialized

    fun init(context: Context) {
        if (ready) return
        prefs = context.applicationContext.getSharedPreferences("claude_memory", Context.MODE_PRIVATE)
    }

    // ---------- Kalıcı bilgiler ----------

    fun facts(): List<String> = list("facts")

    fun remember(fact: String) = synchronized(this) {
        val f = fact.trim()
        if (f.isEmpty() || facts().any { it.equals(f, ignoreCase = true) }) return@synchronized
        save("facts", (facts() + f).takeLast(MAX_FACTS))
    }

    /** İçinde [text] geçen bilgileri siler; silinen sayısını döndürür. */
    fun forget(text: String): Int = synchronized(this) {
        val t = text.lowercase().trim()
        val before = facts()
        val after = before.filterNot { it.lowercase().contains(t) }
        save("facts", after)
        before.size - after.size
    }

    // ---------- Görüşme özetleri ----------

    private fun notes(): List<String> = list("notes")

    /** Görüşme bittikten sonra arka planda özet çıkarır (ucuz modelle). */
    fun summarizeAsync(history: List<JSONObject>, claude: ClaudeClient) {
        if (!ready || history.size < 2) return
        val transcript = history.joinToString("\n") {
            val who = if (it.optString("role") == "user") "Emir" else "Claude"
            val text = it.optString("content")
                .replace(Regex("\\[(Fikir Avcısı|Görev çözücü|Asistan)[^\\]]*\\][\\s\\S]*"), "(sistem: arama nedeni notu)")
            "$who: ${text.take(800)}"
        }.take(8000)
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

    /** Görüşme bitince Claude'a sessiz bir son tur verir: /memories dosyalarını kendisi günceller. */
    fun updateFilesAsync(history: List<JSONObject>, claude: ClaudeClient) {
        if (!ready || history.size < 2) return
        thread(name = "memory-files") {
            try {
                val msgs = JSONArray(history)
                msgs.put(
                    JSONObject().put("role", "user").put(
                        "content",
                        "[Asistan: görüşme bitti. Sesli cevap verme. memory aracıyla /memories dosyalarını güncelle: " +
                            "Emir'in yeni tercihlerini, kararları ve bekleyen işleri kısa maddelerle yaz; eskimiş ya da yanlış olanları sil. " +
                            "Dosyalar kısa kalsın. Önemli bir şey yoksa hiçbir şey yazma. Bitince sadece 'tamam' yaz.]"
                    )
                )
                claude.ask(msgs, object : ClaudeClient.Listener {
                    override fun onSentence(text: String) {}
                    override fun onToolStart(name: String) {}
                    override fun onRetryWait(seconds: Int) {}
                    override fun confirm(question: String) = false
                })
            } catch (e: Exception) {
                AppLog.log("Hafıza dosyaları güncellenemedi: ${e.message}")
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
                "${it.optString("repo").substringAfter('/')}: ${it.optString("title")} (${it.optString("status")}" +
                    (if (it.has("issue_url")) ", issue açıldı" else "") + ")"
            }).append(". ")
        }
        if (sb.isEmpty()) return ""
        return "HAFIZA (Emir sorarsa ya da konu açılırsa kullan; kendiliğinden sayıp dökme): $sb"
    }

    // ---------- yardımcılar ----------

    private fun list(key: String): List<String> {
        if (!ready) return emptyList()
        val arr = JSONArray(prefs.getString(key, "[]"))
        return List(arr.length()) { arr.getString(it) }
    }

    private fun save(key: String, items: List<String>) = prefs.edit().putString(key, JSONArray(items).toString()).apply()
}
