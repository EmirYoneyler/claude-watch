package com.emir.watchbttest

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.emir.watchbttest.ideas.GitHub
import com.emir.watchbttest.ideas.IdeaInbox
import kotlin.concurrent.thread

/**
 * Raporu uygulamanın içinde gösterir. idea-scout özel bir repo olduğu için GitHub linki, tarayıcıda
 * giriş yapılmamışsa açılmıyor; burada rapor telefondaki GitHub anahtarıyla okunur.
 */
class ReportActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight)
        super.onCreate(savedInstanceState)
        val heading = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Rapor" }
        title = "Rapor"
        val pad = dp(16)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        root.addView(TextView(this).apply {
            text = heading; textSize = 20f; setTypeface(typeface, Typeface.BOLD); setPadding(0, 0, 0, dp(8))
        })
        val review = IdeaInbox.parseReview(intent.getStringExtra(EXTRA_REVIEW).orEmpty())
        if (review != null) root.addView(reviewCard(review.first, review.second))
        val body = TextView(this).apply { text = "Yükleniyor..."; textSize = 15f; setTextIsSelectable(true) }
        root.addView(body)
        setContentView(ScrollView(this).apply { addView(root) })

        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        if (path.isBlank()) { // yalnızca denetçi kartı var, okunacak rapor yok
            body.visibility = android.view.View.GONE
            return
        }
        thread {
            val text = try {
                val res = GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/contents/$path", raw = true)
                if (res.ok) plain(res.body) else "Rapor okunamadı (${res.code})."
            } catch (e: Exception) {
                "Rapor okunamadı: ${e.message}"
            }
            runOnUiThread { body.text = text }
        }
    }

    /** Bağımsız denetçinin kararı için ayrı kart: onay yeşil, itiraz turuncu. */
    private fun reviewCard(ok: Boolean, why: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setBackgroundColor(if (ok) 0x3343A047 else 0x33FB8C00)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        addView(TextView(context).apply {
            text = if (ok) "🔍 Bağımsız gözden geçirme: ONAY" else "🔍 Bağımsız gözden geçirme: İTİRAZ"
            textSize = 16f; setTypeface(typeface, Typeface.BOLD)
        })
        if (why.isNotBlank()) addView(TextView(context).apply { text = why; textSize = 14f; setPadding(0, dp(4), 0, 0) })
    }

    /** Markdown işaretlerini sadeleştirir; ekranda düz metin olarak okunur. */
    private fun plain(md: String) = md.lines().joinToString("\n") { l ->
        l.replace(Regex("^#{1,6}\\s*"), "")
            .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("^\\s*[-*]\\s+"), "• ")
    }.trim()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_PATH = "path"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_REVIEW = "review"

        fun intent(context: Context, path: String, title: String, review: String = ""): Intent =
            Intent(context, ReportActivity::class.java).putExtra(EXTRA_PATH, path).putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_REVIEW, review)
    }
}
