package com.emir.watchbttest

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.emir.watchbttest.tools.JobTour

/** Sessiz mod ekranı: Claude'a yaz, cevabı yazılı al. Mantık [TextChat]'te. */
class ChatActivity : AppCompatActivity() {

    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private lateinit var status: TextView
    private lateinit var snippetBox: LinearLayout
    private lateinit var snippetTitle: TextView
    private lateinit var snippetText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight)
        super.onCreate(savedInstanceState)
        VoiceSession.init(this)
        AssistantService.start(this)
        setContentView(buildUi())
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
        val pad = dp(12)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "Claude'a yaz"
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(Button(this).apply {
            text = "Yeni sohbet"
            isAllCaps = false
            setOnClickListener { TextChat.endSession() }
        })
        root.addView(top)
        status = TextView(this).apply { textSize = 12f; setPadding(0, 0, 0, dp(4)) }
        root.addView(status)

        // "Şunu aç": anlatılan işin ilgili dosya parçası
        snippetBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val snipTop = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        snippetTitle = TextView(this).apply { textSize = 13f; setTypeface(typeface, Typeface.BOLD) }
        snipTop.addView(snippetTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        snipTop.addView(Button(this).apply {
            text = "Kapat"
            isAllCaps = false
            setOnClickListener { JobTour.shown = null; showSnippet() }
        })
        snippetBox.addView(snipTop)
        snippetText = TextView(this).apply { textSize = 11f; typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        snippetBox.addView(ScrollView(this).apply { addView(snippetText) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220)))
        root.addView(snippetBox)

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(this).apply { addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        input = EditText(this).apply {
            hint = "Mesaj yaz ('beni ara' yazarsan sesle devam ederiz)"
            imeOptions = EditorInfo.IME_ACTION_SEND
            maxLines = 4
            setOnEditorActionListener { _, id, _ ->
                if (id == EditorInfo.IME_ACTION_SEND) { submit(); true } else false
            }
        }
        bar.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        sendBtn = Button(this).apply {
            text = "Gönder"
            isAllCaps = false
            setOnClickListener { submit() }
        }
        bar.addView(sendBtn)
        root.addView(bar)
        return root
    }

    private fun submit() {
        val t = input.text.toString()
        if (t.isBlank()) return
        input.setText("")
        TextChat.send(this, t)
    }

    private fun render() {
        list.removeAllViews()
        TextChat.lines.forEach { line ->
            list.addView(TextView(this).apply {
                val sb = android.text.SpannableStringBuilder((if (line.fromUser) "Sen: " else "Claude: ") + line.text)
                if (line.sources.isNotEmpty()) {
                    sb.append("\n\nKaynaklar:")
                    line.sources.forEach { (title, url) ->
                        sb.append("\n• ")
                        val start = sb.length
                        sb.append(title.take(60))
                        sb.setSpan(android.text.style.URLSpan(url), start, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    movementMethod = android.text.method.LinkMovementMethod.getInstance()
                }
                text = sb
                textSize = 15f
                setTextIsSelectable(true)
                if (line.fromUser) setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(6), 0, dp(6))
            })
        }
        status.text = when {
            TextChat.waitingConfirm -> "Onayını bekliyor: evet ya da hayır yaz"
            TextChat.busy -> "Claude yazıyor…"
            else -> ""
        }
        sendBtn.isEnabled = !TextChat.busy || TextChat.waitingConfirm
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
