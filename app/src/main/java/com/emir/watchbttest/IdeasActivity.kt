package com.emir.watchbttest

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.emir.watchbttest.ideas.GitHub
import com.emir.watchbttest.ideas.IdeaInbox
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * Fikirler ve taramalar: Fikir Avcısı'nın bulduğu tüm fikirler (aranmayanlar dahil), her taramanın
 * raporu (neye bakıldı, ne elendi, neden) ve arka plan işlerinin sonuçları.
 */
class IdeasActivity : AppCompatActivity() {

    private lateinit var root: LinearLayout
    private lateinit var runsBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight)
        super.onCreate(savedInstanceState)
        title = "Fikirler ve taramalar"
        IdeaInbox.init(this)
        val pad = dp(16)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        setContentView(ScrollView(this).apply { addView(root) })
        render()
        // Kutuyu tazele, sonra yeniden çiz
        thread {
            IdeaInbox.checkBlocking(this)
            IdeaInbox.refreshJobsNow()
            runOnUiThread { render() }
            loadRuns()
        }
    }

    private fun render() {
        root.removeAllViews()
        header("Fikirler")
        note("Fikir Avcısı'nın bulduğu her şey, en yenisi üstte. 7 ve üstü puanlılar için arar, diğerleri sadece burada ve bildirimde.")
        val ideas = IdeaInbox.ideas().reversed()
        if (ideas.isEmpty()) note("Henüz fikir yok.")
        ideas.forEach { ideaCard(it) }

        header("Taramalar")
        note("Her taramada neye bakıldı, hangi adaylar elendi ve neden.")
        runsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        runsBox.addView(text("Yükleniyor...", 14f))
        root.addView(runsBox)

        header("Arka plan işleri")
        val jobs = IdeaInbox.prs().reversed()
        if (jobs.isEmpty()) note("Henüz iş yok.")
        jobs.forEach { jobCard(it) }
    }

    private fun ideaCard(i: JSONObject) {
        val box = card()
        val kind = when (i.optString("kind")) {
            "rethink" -> "büyük fikir"; "similar" -> "benzer ürün"; "new_project" -> "yeni proje"
            "brainstorm" -> "beyin fırtınası"; else -> "geliştirme"
        }
        val status = when (i.optString("status")) {
            "heard" -> "konuşuldu"; "issue" -> "görev açıldı"; "old" -> "eski"; else -> "yeni"
        }
        box.addView(text("${fmtScore(i)} · ${i.optString("repo").substringAfter('/')} · $kind · $status", 12f, dim = true))
        box.addView(text(i.optString("title"), 16f, bold = true))
        box.addView(text(i.optString("idea"), 14f))
        val news = i.optString("news_title")
        if (news.isNotBlank()) box.addView(text("Haber: $news (${i.optString("news_source")})", 12f, dim = true))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(smallButton("📞 Bunu konuşalım") { IdeaInbox.callAbout(i, test = true) })
        i.optString("news_url").takeIf { it.startsWith("http") }?.let { url -> row.addView(smallButton("🔗 Haber") { open(url) }) }
        i.optString("issue_url").takeIf { it.startsWith("http") }?.let { url -> row.addView(smallButton("📝 Görev") { open(url) }) }
        box.addView(row)
        root.addView(box)
    }

    private fun jobCard(j: JSONObject) {
        val box = card()
        val st = when (j.optString("status")) {
            "ready" -> "✅ PR hazır"; "report" -> "📄 rapor"; "nochange" -> "ℹ️ değişiklik yok"; else -> "⚠️ tamamlanamadı"
        }
        box.addView(text("${j.optString("created_at").take(16).replace('T', ' ')} · $st" +
            (if (j.optBoolean("merged")) " · birleştirildi" else ""), 12f, dim = true))
        box.addView(text(j.optString("title"), 16f, bold = true))
        box.addView(text(j.optString("summary"), 14f))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        j.optString("pr_url").takeIf { it.startsWith("http") }?.let { url -> row.addView(smallButton("🔗 PR") { open(url) }) }
        j.optString("report_path").takeIf { it.isNotBlank() }?.let { path ->
            row.addView(smallButton("📄 Rapor") { startActivity(ReportActivity.intent(this, path, j.optString("title"))) })
        }
        if (row.childCount > 0) box.addView(row)
        root.addView(box)
    }

    private fun loadRuns() {
        val res = try {
            GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/contents/state/runs.json", raw = true)
        } catch (e: Exception) {
            null
        }
        runOnUiThread {
            runsBox.removeAllViews()
            if (res == null || !res.ok) {
                runsBox.addView(text("Tarama raporları okunamadı (${res?.code ?: "bağlantı"}).", 14f))
                return@runOnUiThread
            }
            val arr = JSONArray(res.body)
            for (k in arr.length() - 1 downTo 0) runCard(arr.getJSONObject(k))
        }
    }

    private fun runCard(r: JSONObject) {
        val box = card()
        box.addView(text("Tarama · ${r.optString("time").take(16).replace('T', ' ')}", 16f, bold = true))
        val structured = r.has("ideas") || r.has("rejected") || r.has("sources")
        if (!structured) {
            // Eski kayıtlar: sadece ham rapor var; teknik satırları atla, sade kısmı göster
            val plain = r.optString("text").lines()
                .filterNot { l -> listOf("Çalışma:", "Repo kartları", "Haber toplama", "WebFetch", "Değerlendirilen", "seen", "state/")
                    .any { l.contains(it) } }
                .joinToString("\n").trim()
            box.addView(text(plain.ifBlank { "Bu tarama için ayrıntı yok." }, 13f))
        } else {
            r.optString("sources").takeIf { it.isNotBlank() }?.let {
                box.addView(text("Baktığı yerler: $it", 12f, dim = true))
            }
            val ideas = r.optJSONArray("ideas")
            box.addView(text(
                if (ideas == null || ideas.length() == 0) "Bu taramada sana değecek bir fikir çıkmadı."
                else "Çıkan fikirler:\n" + List(ideas.length()) { "• " + ideas.getString(it) }.joinToString("\n"), 14f
            ))
            val rej = r.optJSONArray("rejected")
            if (rej != null && rej.length() > 0) {
                box.addView(text("Baktı ama eledi:", 14f, bold = true))
                for (k in 0 until rej.length()) {
                    val x = rej.getJSONObject(k)
                    val line = "• ${x.optString("title")}" +
                        (if (x.has("score")) " (${x.optString("score")})" else "") +
                        (x.optString("repo").takeIf { it.isNotBlank() }?.let { " → $it" } ?: "") +
                        ": ${x.optString("reason")}"
                    val tv = text(line, 13f)
                    x.optString("url").takeIf { it.startsWith("http") }?.let { url -> tv.setOnClickListener { open(url) } }
                    box.addView(tv)
                }
            }
        }
        runsBox.addView(box)
    }

    // ---------- görünüm yardımcıları ----------

    private fun fmtScore(i: JSONObject) = String.format(java.util.Locale.US, "%.1f", i.optDouble("score"))

    private fun header(t: String) = root.addView(TextView(this).apply {
        text = t; textSize = 20f; setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(18), 0, dp(4))
    })

    private fun note(t: String) = root.addView(text(t, 13f, dim = true))

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setBackgroundColor(0x22888888)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(8) }
    }

    private fun text(t: String, size: Float, bold: Boolean = false, dim: Boolean = false) = TextView(this).apply {
        text = t; textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        if (dim) alpha = 0.7f
        setPadding(0, dp(2), 0, dp(2))
        setTextIsSelectable(false)
    }

    private fun smallButton(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 13f
        setOnClickListener { onClick() }
    }

    private fun open(url: String) = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) {
        AppLog.log("Link açılamadı: $url")
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @Suppress("unused")
    private fun View.gone() { visibility = View.GONE }
}
