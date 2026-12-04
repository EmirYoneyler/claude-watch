package com.emir.watchbttest

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.emir.watchbttest.tools.JobTour
import com.emir.watchbttest.ui.Palette

/** Sessiz mod ekranı: Claude'a yaz, cevabı yazılı al. Mantık [TextChat]'te. */
class ChatActivity : AppCompatActivity() {

    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: TextView
    private lateinit var status: TextView
    private lateinit var snippetBox: LinearLayout
    private lateinit var snippetTitle: TextView
    private lateinit var snippetText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        super.onCreate(savedInstanceState)
        window.statusBarColor = Palette.BG
        window.navigationBarColor = Palette.BG
        VoiceSession.init(this)
        AssistantService.start(this)
        setContentView(buildUi())
        // Başka sayfadan "bunu dene" ile gelindiyse mesaj kutusu hazır dolu gelir
        intent.getStringExtra(EXTRA_PREFILL)?.let { input.setText(it); input.setSelection(it.length) }
    }

    override fun onResume() {
        super.onResume()
        TextChat.onChange = { render() }
        render()
        showSnippet()
    }

    private fun showSnippet() {
        val s = JobTour.shown
        snippetBox.visibility = if (s == null) View.GONE else View.VISIBLE
        if (s != null) { snippetTitle.text = s.first; snippetText.text = s.second }
    }

    override fun onPause() {
        TextChat.onChange = null
        super.onPause()
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BG)
            setPadding(dp(6), dp(20), dp(12), dp(10))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "‹"; textSize = 32f; setTextColor(Palette.TEXT); gravity = Gravity.CENTER
            isClickable = true; setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, 0, 0) }
        titles.addView(TextView(this).apply {
            text = "Claude'a yaz"; textSize = 21f; setTextColor(Palette.TEXT); setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        })
        status = TextView(this).apply { textSize = 12f; setTextColor(Palette.MUTED) }
        titles.addView(status)
        top.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(chip("Geçmiş") { startActivity(Intent(this, ConversationsActivity::class.java)) })
        top.addView(chip("Yeni") { TextChat.endSession() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        root.addView(top)

        // "Şunu aç": anlatılan işin ilgili dosya parçası
        snippetBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = round(Palette.CARD, dp(14).toFloat())
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val snipTop = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        snippetTitle = TextView(this).apply { textSize = 13f; setTextColor(Palette.TEXT); setTypeface(Typeface.DEFAULT, Typeface.BOLD) }
        snipTop.addView(snippetTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        snipTop.addView(chip("Kapat") { JobTour.shown = null; showSnippet() })
        snippetBox.addView(snipTop)
        snippetText = TextView(this).apply { textSize = 11f; setTextColor(Palette.SOFT); typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        snippetBox.addView(ScrollView(this).apply { addView(snippetText) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220)))
        root.addView(snippetBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(6), dp(8), 0, 0)
        })

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(8), 0, dp(8)) }
        scroll = ScrollView(this).apply { addView(list); isVerticalScrollBarEnabled = false }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = round(Palette.CARD, dp(24).toFloat())
            setPadding(dp(16), dp(4), dp(6), dp(4))
        }
        input = EditText(this).apply {
            hint = "Mesaj yaz ('beni ara' → sesle devam)"
            setHintTextColor(Palette.MUTED)
            setTextColor(Palette.TEXT)
            textSize = 15f
            background = null
            imeOptions = EditorInfo.IME_ACTION_SEND
            maxLines = 4
            setOnEditorActionListener { _, id, _ ->
                if (id == EditorInfo.IME_ACTION_SEND) { submit(); true } else false
            }
        }
        bar.addView(TextView(this).apply {
            text = "📎"; textSize = 18f; gravity = Gravity.CENTER
            isClickable = true; setOnClickListener { pickFile.launch(arrayOf("text/*", "application/json", "application/xml", "application/octet-stream")) }
        }, LinearLayout.LayoutParams(dp(36), dp(40)))
        bar.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sendBtn = TextView(this).apply {
            text = "➤"
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(Palette.ACCENT, dp(20).toFloat()), null)
            isClickable = true
            setOnClickListener { submit() }
        }
        bar.addView(sendBtn, LinearLayout.LayoutParams(dp(40), dp(40)))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(6), dp(6), 0, 0)
        })
        return root
    }

    private val pickFile = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val app = applicationContext
        Thread {
            val r = com.emir.watchbttest.files.FileIntake.add(app, uri)
            runOnUiThread {
                if (r.file != null) TextChat.attach(app, r.file) else android.widget.Toast.makeText(this, r.error ?: "Dosya eklenemedi", android.widget.Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun submit() {
        val t = input.text.toString()
        if (t.isBlank()) return
        input.setText("")
        TextChat.send(this, t)
    }

    private fun render() {
        list.removeAllViews()
        if (TextChat.lines.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "Sesle konuşamadığında buradan yaz. Claude aynı araçları ve hafızayı kullanır.\n\n" +
                    "Saatten de yazabilirsin: ClaudeWatch → Yaz."
                textSize = 14f
                setTextColor(Palette.MUTED)
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(60), dp(24), 0)
            })
        }
        TextChat.lines.forEach { line ->
            val mine = line.fromUser
            val bubble = TextView(this).apply {
                val sb = android.text.SpannableStringBuilder(line.text)
                if (line.sources.isNotEmpty()) {
                    sb.append("\n\nKaynaklar:")
                    line.sources.forEach { (title, url) ->
                        sb.append("\n• ")
                        val start = sb.length
                        sb.append(title.take(60))
                        sb.setSpan(android.text.style.URLSpan(url), start, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    movementMethod = android.text.method.LinkMovementMethod.getInstance()
                    setLinkTextColor(0xFFF0B49E.toInt())
                }
                text = sb
                textSize = 15f
                setTextColor(if (mine) Color.WHITE else Palette.TEXT)
                setLineSpacing(0f, 1.15f)
                setTextIsSelectable(true)
                background = round(if (mine) Palette.ACCENT else Palette.CARD, dp(16).toFloat())
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            val wrap = LinearLayout(this).apply { gravity = if (mine) Gravity.END else Gravity.START }
            wrap.addView(bubble, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (mine) marginStart = dp(48) else marginEnd = dp(48)
            })
            list.addView(wrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        status.text = when {
            TextChat.waitingConfirm -> "Onayını bekliyor: evet ya da hayır yaz"
            TextChat.busy -> "Claude yazıyor…"
            TextChat.pendingFileNames.isNotEmpty() -> "📎 ${TextChat.pendingFileNames.joinToString(", ")} · mesajınla gidecek"
            else -> "Sessiz mod"
        }
        val canSend = !TextChat.busy || TextChat.waitingConfirm
        sendBtn.isEnabled = canSend
        sendBtn.alpha = if (canSend) 1f else 0.4f
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun chip(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        setTextColor(Palette.TEXT)
        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(Palette.CARD, dp(14).toFloat()), null)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        isClickable = true
        setOnClickListener { onClick() }
    }

    companion object {
        const val EXTRA_PREFILL = "prefill"
        fun intent(context: android.content.Context, prefill: String): Intent =
            Intent(context, ChatActivity::class.java).putExtra(EXTRA_PREFILL, prefill)
    }

    private fun round(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = radius }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
