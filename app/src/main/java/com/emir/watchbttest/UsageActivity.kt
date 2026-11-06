package com.emir.watchbttest

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Kullanım: bugün / bu ay toplamı ve her görüşme için küçük bir çubuk grafik. */
class UsageActivity : AppCompatActivity() {

    private val accent = Color.parseColor("#D97757")
    private val fmt = SimpleDateFormat("d MMM HH:mm", Locale("tr", "TR"))

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight)
        super.onCreate(savedInstanceState)
        title = "Kullanım"
        Usage.init(this)
        val pad = dp(16)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        val today = Usage.total { Usage.isToday(it) }
        val month = Usage.total { Usage.isThisMonth(it) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(stat("Bugün", Usage.cents(today.cost()), "${kTok(today.tokens)} token"), weight())
        row.addView(stat("Bu ay", Usage.cents(month.cost()), "${kTok(month.tokens)} token"), weight())
        root.addView(row)
        root.addView(text(
            "İnternet araması: bugün ${today.webSearches}/${Config.WEB_SEARCH_MAX_PER_DAY} (~${Usage.cents(today.webSearches * Config.PRICE_WEB_SEARCH)}), " +
                "bu ay ${month.webSearches} (~${Usage.cents(month.webSearches * Config.PRICE_WEB_SEARCH)}). Arama başına ayrı ücretlenir; günlük sınır dolunca arama kapanır.",
            13f
        ).apply { setPadding(0, dp(8), 0, dp(4)) })

        val cacheShare = if (month.input + month.cacheRead + month.cacheWrite > 0)
            100 * month.cacheRead / (month.input + month.cacheRead + month.cacheWrite) else 0
        root.addView(text("Önbellekten okunan: %$cacheShare (ne kadar yüksekse o kadar ucuz)", 13f, dim = true))
        root.addView(text("Sadece saatten konuşmaları sayar. Fikir Avcısı ve arka plan işleri aboneliğinden gider. " +
            "Tutar yaklaşık; kesin rakam Anthropic konsolunda.", 12f, dim = true))

        root.addView(text("Görüşmeler", 18f, bold = true).apply { setPadding(0, dp(16), 0, dp(6)) })
        val sessions = Usage.sessions().reversed().take(40)
        if (sessions.isEmpty()) root.addView(text("Henüz kayıt yok. Bir görüşme yapınca burada görünür.", 14f))
        val max = sessions.maxOfOrNull { Usage.Delta.from(it).cost() }?.takeIf { it > 0 } ?: 1.0
        sessions.forEach { s ->
            val d = Usage.Delta.from(s)
            val mins = ((s.optLong("end") - s.optLong("t")) / 60000).coerceAtLeast(0)
            root.addView(text("${fmt.format(Date(s.optLong("t")))} · ${mins} dk · ${s.optString("label").ifBlank { "görüşme" }}", 13f))
            root.addView(bar((d.cost() / max).toFloat(), Usage.cents(d.cost())))
            root.addView(text(
                "${kTok(d.tokens)} token · giriş ${kTok(d.input)} · önbellek ${kTok(d.cacheRead)} okuma / ${kTok(d.cacheWrite)} yazma · " +
                    "çıkış ${kTok(d.output)} · ${d.requests} istek" + (if (d.webSearches > 0) " · ${d.webSearches} arama (${Usage.cents(d.webSearches * Config.PRICE_WEB_SEARCH)})" else ""),
                11f, dim = true
            ).apply { setPadding(0, 0, 0, dp(10)) })
        }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun bar(frac: Float, label: String): View {
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(22))
            setBackgroundColor(0x22888888)
        }
        val fill = View(this).apply { setBackgroundColor(accent) }
        frame.addView(fill, FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.post {
            fill.layoutParams = FrameLayout.LayoutParams((frame.width * frac.coerceIn(0.02f, 1f)).toInt(), FrameLayout.LayoutParams.MATCH_PARENT)
        }
        frame.addView(TextView(this).apply {
            text = label; textSize = 12f; setPadding(dp(6), 0, dp(6), 0); gravity = android.view.Gravity.CENTER_VERTICAL
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT))
        return frame
    }

    private fun stat(title: String, value: String, sub: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setBackgroundColor(0x22888888)
        addView(text(title, 13f, dim = true))
        addView(text(value, 24f, bold = true).apply { setTextColor(accent) })
        addView(text(sub, 12f, dim = true))
    }

    private fun weight() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }

    private fun kTok(n: Long) = if (n >= 1000) String.format(Locale.US, "%.1fk", n / 1000.0) else n.toString()

    private fun text(t: String, size: Float, bold: Boolean = false, dim: Boolean = false) = TextView(this).apply {
        text = t; textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        if (dim) alpha = 0.7f
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
