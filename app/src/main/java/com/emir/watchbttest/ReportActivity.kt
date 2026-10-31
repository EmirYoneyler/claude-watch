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
        val body = TextView(this).apply { text = "Yükleniyor..."; textSize = 15f; setTextIsSelectable(true) }
        root.addView(body)
        setContentView(ScrollView(this).apply { addView(root) })

        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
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

        fun intent(context: Context, path: String, title: String): Intent =
            Intent(context, ReportActivity::class.java).putExtra(EXTRA_PATH, path).putExtra(EXTRA_TITLE, title)
    }
}
