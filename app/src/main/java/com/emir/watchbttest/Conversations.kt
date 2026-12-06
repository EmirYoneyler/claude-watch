package com.emir.watchbttest

import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import com.emir.watchbttest.ui.Page
import com.emir.watchbttest.ui.Palette
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Görüşme arşivi: biten her sesli görüşme ve yazışma (son 60) yalnızca telefonda saklanır,
 * "Geçmiş" sayfasında okunur. Gece rüyasının 36 saatlik dökümünden ayrıdır.
 */
object Conversations {

    private const val MAX = 60
    private var file: File? = null

    fun init(context: Context) {
        if (file == null) file = File(context.applicationContext.filesDir, "conversations.json")
    }

    @Synchronized
    fun save(source: String, history: List<JSONObject>) {
        val f = file ?: return
        val msgs = JSONArray()
        history.forEach { m ->
            val raw = m.optString("content")
            val text = raw
                .replace(Regex("\\n?\\[İşlem kaydı:[^\\]]*\\]?"), "")
                .trim()
            if (text.isEmpty() || text.startsWith("[")) return@forEach // sistem notları
            val o = JSONObject().put("u", m.optString("role") == "user").put("text", text.take(4000))
            // Refleksle (Claude'a gitmeden) cevaplanan asistan mesajı etiketlenir
            if (raw.contains("[İşlem kaydı: refleks ")) o.put("reflex", true)
            msgs.put(o)
        }
        if (msgs.length() == 0) return
        val all = read()
        all.put(JSONObject().put("t", System.currentTimeMillis()).put("src", source).put("msgs", msgs))
        while (all.length() > MAX) all.remove(0)
        try { f.writeText(all.toString()) } catch (e: Exception) { AppLog.log("Görüşme arşivi yazılamadı: ${e.message}") }
    }

    /** En yenisi önce. */
    @Synchronized
    fun list(): List<JSONObject> {
        val a = read()
        return List(a.length()) { a.getJSONObject(it) }.reversed()
    }

    @Synchronized
    fun delete(t: Long) {
        val f = file ?: return
        val a = read()
        val out = JSONArray()
        for (i in 0 until a.length()) a.getJSONObject(i).let { if (it.optLong("t") != t) out.put(it) }
        f.writeText(out.toString())
    }

    private fun read(): JSONArray = try {
        file?.takeIf { it.exists() }?.let { JSONArray(it.readText()) } ?: JSONArray()
    } catch (e: Exception) {
        JSONArray()
    }
}

/** Geçmiş görüşmelerin listesi; dokununca konuşmanın tamamı. */
class ConversationsActivity : Page() {

    override val pageTitle = "Görüşme geçmişi"
    private var filter = 0

    override fun onReady() {
        Conversations.init(this)
    }

    override fun onResume() {
        super.onResume()
        rerender()
    }

    override fun render() {
        val all = Conversations.list()
        setSubtitle("${all.size} görüşme · yalnızca bu telefonda")
        val voice = all.count { it.optString("src") != "yazılı" }
        chips(listOf("Hepsi ${all.size}", "Sesli $voice", "Yazılı ${all.size - voice}"), filter) { filter = it }
        // Claude'un aramaları (açılmayanlar dahil): Emir "beni aramışsın" dediğinde burada da görsün
        CallLog.init(this)
        val calls = CallLog.list().filter { System.currentTimeMillis() - it.optLong("t") < 3 * 86_400_000L }
        if (calls.isNotEmpty() && filter != 2) {
            section("Claude'un aramaları", "Son 3 gün")
            calls.take(8).forEach { c ->
                val st = c.optString("state")
                val cc = card()
                cc.meta("${if (st == "answered") "📞" else "📵"} ${date(c.optLong("t"))}  ·  ${CallLog.label(st)}",
                    if (st == "answered") Palette.MUTED else Palette.ACCENT)
                cc.body(c.optString("reason"))
            }
            section("Görüşmeler")
        }
        val list = when (filter) {
            1 -> all.filter { it.optString("src") != "yazılı" }
            2 -> all.filter { it.optString("src") == "yazılı" }
            else -> all
        }
        if (list.isEmpty()) { empty("Henüz kayıtlı görüşme yok. Bir görüşme ya da yazışma bitince burada görünür."); return }
        list.forEach { c ->
            val msgs = c.optJSONArray("msgs") ?: JSONArray()
            val first = (0 until msgs.length()).map { msgs.getJSONObject(it) }.firstOrNull { it.optBoolean("u") }?.optString("text")
            val t = c.optLong("t")
            val cc = card(onClick = { startActivity(ConversationActivity.intent(this, t)) })
            cc.meta("${if (c.optString("src") == "yazılı") "💬 Yazışma" else "📞 Sesli"}  ·  ${date(t)}  ·  ${msgs.length()} mesaj")
            cc.heading(first?.take(80) ?: "Claude'un araması")
            val last = (0 until msgs.length()).map { msgs.getJSONObject(it) }.lastOrNull { !it.optBoolean("u") }?.optString("text")
            if (last != null) cc.body(last, maxLines = 2)
        }
    }
}

/** Tek bir görüşmenin tamamı, balonlarla. */
class ConversationActivity : Page() {

    override val pageTitle = "Görüşme"

    override fun onReady() {
        Conversations.init(this)
    }

    override fun render() {
        val t = intent.getLongExtra(EXTRA_T, 0)
        val c = Conversations.list().firstOrNull { it.optLong("t") == t }
        if (c == null) { empty("Görüşme bulunamadı."); return }
        setSubtitle("${if (c.optString("src") == "yazılı") "Yazışma" else "Sesli görüşme"} · ${date(t, "d MMMM yyyy HH:mm")}")
        setAction("Sil") {
            confirm("Görüşme silinsin mi?", "Bu kayıt arşivden silinir.", "Sil") { Conversations.delete(t); finish() }
        }
        val msgs = c.optJSONArray("msgs") ?: JSONArray()
        for (i in 0 until msgs.length()) {
            val m = msgs.getJSONObject(i)
            val mine = m.optBoolean("u")
            val bubble = label(m.optString("text") + if (m.optBoolean("reflex")) "\n⚡ refleks" else "", 15f, if (mine) android.graphics.Color.WHITE else Palette.TEXT).apply {
                background = round(if (mine) Palette.ACCENT else Palette.CARD, dp(16).toFloat())
                setPadding(dp(14), dp(10), dp(14), dp(10))
                setTextIsSelectable(true)
            }
            val wrap = LinearLayout(this).apply { gravity = if (mine) Gravity.END else Gravity.START }
            wrap.addView(bubble, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (mine) marginStart = dp(48) else marginEnd = dp(48)
            })
            content.addView(wrap, lp(top = 8))
        }
    }

    companion object {
        private const val EXTRA_T = "t"
        fun intent(context: Context, t: Long): Intent = Intent(context, ConversationActivity::class.java).putExtra(EXTRA_T, t)
    }
}
