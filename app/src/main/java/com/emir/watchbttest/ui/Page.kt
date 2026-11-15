package com.emir.watchbttest.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Uygulamanın renkleri (saatle aynı turuncu vurgu). */
object Palette {
    const val BG = 0xFF141413.toInt()
    const val CARD = 0xFF1F1E1D.toInt()
    const val BTN = 0xFF2B2A28.toInt()
    const val LINE = 0xFF34332F.toInt()
    const val ACCENT = 0xFFD97757.toInt()
    const val TEXT = 0xFFF5F4EF.toInt()
    const val SOFT = 0xFFCFCCC4.toInt()
    const val MUTED = 0xFF9C9890.toInt()
    const val OK = 0xFF7FC48A.toInt()
    const val WARN = 0xFFE8A15A.toInt()
    const val BAD = 0xFFE5736B.toInt()
}

/**
 * Bütün alt sayfaların ortak iskeleti: üstte geri oku + başlık + isteğe bağlı sağ buton,
 * altında kaydırılan içerik. Sayfa [render] içinde [content]'i baştan çizer; sekme ve süzgeç
 * değişince [render] yeniden çağrılır.
 */
abstract class Page : AppCompatActivity() {

    protected val main = Handler(Looper.getMainLooper())
    protected val tr = Locale("tr", "TR")
    protected lateinit var content: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var subView: TextView
    private lateinit var actionView: TextView
    private lateinit var scroll: ScrollView

    abstract val pageTitle: String

    /** İçeriği çizer (ana iş parçacığında). */
    abstract fun render()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        super.onCreate(savedInstanceState)
        window.statusBarColor = Palette.BG
        window.navigationBarColor = Palette.BG

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Palette.BG) }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(20), dp(12), dp(8))
        }
        bar.addView(TextView(this).apply {
            text = "‹"
            textSize = 32f
            setTextColor(Palette.TEXT)
            gravity = Gravity.CENTER
            background = pressable(Palette.BG, dp(20).toFloat())
            isClickable = true
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, 0, 0) }
        titleView = TextView(this).apply {
            text = pageTitle
            textSize = 21f
            setTextColor(Palette.TEXT)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        subView = TextView(this).apply { textSize = 12f; setTextColor(Palette.MUTED); visibility = View.GONE }
        titles.addView(titleView)
        titles.addView(subView)
        bar.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actionView = TextView(this).apply {
            textSize = 14f
            setTextColor(Palette.ACCENT)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = pressable(Palette.CARD, dp(14).toFloat())
            isClickable = true
            visibility = View.GONE
        }
        bar.addView(actionView)
        root.addView(bar)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(40))
        }
        scroll = ScrollView(this).apply { addView(content); isVerticalScrollBarEnabled = false }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        onReady()
        rerender()
    }

    /** Sayfanın ilk çizimden önceki hazırlığı (init çağrıları, arka plan yüklemesi). */
    open fun onReady() {}

    protected fun rerender() {
        content.removeAllViews()
        render()
    }

    protected fun setSubtitle(text: String?) {
        subView.text = text.orEmpty()
        subView.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    protected fun setAction(label: String?, action: (() -> Unit)? = null) {
        actionView.text = label.orEmpty()
        actionView.visibility = if (label == null) View.GONE else View.VISIBLE
        actionView.setOnClickListener { action?.invoke() }
    }

    protected fun scrollTop() = scroll.post { scroll.scrollTo(0, 0) }

    // ---------- Bileşenler ----------

    /** Sekmeler: seçili olan dolu turuncu. */
    protected fun tabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = round(Palette.CARD, dp(14).toFloat())
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        labels.forEachIndexed { i, l ->
            row.addView(TextView(this).apply {
                text = l
                textSize = 13f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(if (i == selected) Color.WHITE else Palette.MUTED)
                background = if (i == selected) round(Palette.ACCENT, dp(11).toFloat()) else null
                setPadding(dp(6), dp(10), dp(6), dp(10))
                isClickable = true
                setOnClickListener { if (i != selected) { onSelect(i); rerender(); scrollTop() } }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        content.addView(row, lp(top = 4))
    }

    /** Yatay kaydırılan süzgeç çipleri. */
    protected fun chips(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        labels.forEachIndexed { i, l ->
            row.addView(TextView(this).apply {
                text = l
                textSize = 13f
                setTextColor(if (i == selected) Palette.TEXT else Palette.MUTED)
                background = round(if (i == selected) Palette.BTN else Palette.BG, dp(16).toFloat(),
                    if (i == selected) Palette.ACCENT else Palette.LINE)
                setPadding(dp(14), dp(7), dp(14), dp(7))
                isClickable = true
                setOnClickListener { if (i != selected) { onSelect(i); rerender() } }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        }
        content.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }, lp(top = 12))
    }

    protected fun section(title: String, sub: String? = null) {
        content.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(Palette.TEXT)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        }, lp(top = 20))
        if (sub != null) content.addView(label(sub, 12f, Palette.MUTED), lp(top = 2))
    }

    /** Kart; [onClick] verilirse dokunulabilir. */
    protected fun card(parent: LinearLayout = content, onClick: (() -> Unit)? = null, stroke: Int? = null): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = if (onClick != null) pressable(Palette.CARD, dp(16).toFloat(), stroke) else round(Palette.CARD, dp(16).toFloat(), stroke)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            if (onClick != null) {
                isClickable = true
                setOnClickListener { onClick() }
            }
        }
        parent.addView(c, lp(top = 10))
        return c
    }

    protected fun label(t: String, size: Float = 14f, color: Int = Palette.SOFT, bold: Boolean = false) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.15f)
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }

    protected fun LinearLayout.meta(t: String, color: Int = Palette.MUTED) = addView(label(t, 12f, color))
    protected fun LinearLayout.heading(t: String) = addView(label(t, 15f, Palette.TEXT, bold = true), lp(top = 2))
    protected fun LinearLayout.body(t: String, maxLines: Int = Int.MAX_VALUE): TextView {
        val v = label(t, 14f, Palette.SOFT).apply {
            if (maxLines != Int.MAX_VALUE) { this.maxLines = maxLines; ellipsize = TextUtils.TruncateAt.END }
        }
        addView(v, lp(top = 4))
        return v
    }

    protected fun empty(t: String) {
        content.addView(label(t, 14f, Palette.MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(36), dp(16), dp(36))
        }, lp(top = 8))
    }

    protected fun actions(parent: LinearLayout, vararg items: Pair<String, () -> Unit>) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEachIndexed { i, (l, a) ->
            row.addView(button(l, Palette.BTN, Palette.TEXT, a),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i < items.size - 1) marginEnd = dp(8) })
        }
        parent.addView(row, lp(top = 10))
    }

    protected fun primary(parent: LinearLayout, l: String, a: () -> Unit): TextView =
        button(l, Palette.ACCENT, Color.WHITE, a).also { parent.addView(it, lp(top = 10)) }

    protected fun button(l: String, bg: Int, fg: Int, a: () -> Unit) = TextView(this).apply {
        text = l
        textSize = 14f
        setTextColor(fg)
        gravity = Gravity.CENTER
        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        background = pressable(bg, dp(12).toFloat())
        setPadding(dp(10), dp(11), dp(10), dp(11))
        isClickable = true
        setOnClickListener { a() }
    }

    /** Yatay çubuk (oran 0..1) ve üstünde etiket. */
    protected fun bar(parent: LinearLayout, frac: Float, text: String, color: Int = Palette.ACCENT) {
        val frame = FrameLayout(this).apply { background = round(Palette.BTN, dp(6).toFloat()) }
        val fill = View(this).apply { background = round(color, dp(6).toFloat()); alpha = 0.85f }
        frame.addView(fill, FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(label(text, 12f, Palette.TEXT).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.post {
            fill.layoutParams = FrameLayout.LayoutParams((frame.width * frac.coerceIn(0.02f, 1f)).toInt(), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        parent.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24)).apply { topMargin = dp(6) })
    }

    /** Büyük rakam kutuları (ör. bugün / bu ay). */
    protected fun stats(vararg items: Triple<String, String, String>) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEachIndexed { i, (t, v, s) ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = round(Palette.CARD, dp(16).toFloat())
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            box.addView(label(t, 12f, Palette.MUTED))
            box.addView(label(v, 24f, Palette.TEXT, bold = true))
            if (s.isNotBlank()) box.addView(label(s, 12f, Palette.MUTED))
            row.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i < items.size - 1) marginEnd = dp(8) })
        }
        content.addView(row, lp(top = 10))
    }

    protected fun confirm(title: String, msg: String, ok: String, action: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg)
            .setPositiveButton(ok) { _, _ -> action() }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    protected fun info(title: String, msg: String) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("Tamam", null).show()
    }

    protected fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    protected fun openUrl(url: String) = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) {
        toast("Link açılamadı")
    }

    // ---------- Biçim ----------

    protected fun ago(t: Long): String {
        if (t <= 0) return ""
        val m = (System.currentTimeMillis() - t) / 60_000
        return when {
            m < 1 -> "az önce"
            m < 60 -> "$m dk önce"
            m < 24 * 60 -> "${m / 60} sa önce"
            m < 7 * 24 * 60 -> "${m / (24 * 60)} gün önce"
            else -> SimpleDateFormat("d MMM yyyy", tr).format(Date(t))
        }
    }

    protected fun date(t: Long, pattern: String = "d MMM HH:mm") = SimpleDateFormat(pattern, tr).format(Date(t))

    protected fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    protected fun lp(top: Int = 0) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { topMargin = dp(top) }

    protected fun round(color: Int, radius: Float, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (stroke != null) setStroke(dp(1), stroke)
    }

    protected fun pressable(color: Int, radius: Float, stroke: Int? = null) =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(color, radius, stroke), round(Color.WHITE, radius))
}
