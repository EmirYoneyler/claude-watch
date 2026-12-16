package com.emir.watchbttest

import android.content.Context
import android.content.Intent
import com.emir.watchbttest.ideas.GitHub
import com.emir.watchbttest.ideas.IdeaInbox
import com.emir.watchbttest.ui.Page
import com.emir.watchbttest.ui.Palette
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Fikir Avcısı: bulunan bütün fikirler (eskiler dahil, süzgeçli), her taramanın raporu ve arka plan
 * işleri. Bir fikre dokununca ayrıntı sayfası açılır.
 */
class IdeasActivity : Page() {

    override val pageTitle = "Fikir Avcısı"

    private var tab = 0
    private var filter = 0
    private var runs: JSONArray? = null
    private var runsError: String? = null
    private var loading = false

    override fun onReady() {
        IdeaInbox.init(this)
        tab = intent.getIntExtra(EXTRA_TAB, 0)
        setAction("Yenile") { refresh() }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        rerender() // ayrıntı sayfasında durum değişmiş olabilir
    }

    private fun refresh() {
        if (loading) return
        loading = true
        setSubtitle("Güncelleniyor…")
        thread(name = "ideas-refresh") {
            try { IdeaInbox.checkBlocking(this) } catch (e: Exception) { }
            try { IdeaInbox.refreshJobsNow() } catch (e: Exception) { }
            val res = try {
                GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/contents/state/runs.json", raw = true)
            } catch (e: Exception) {
                null
            }
            main.post {
                loading = false
                if (res != null && res.ok) {
                    runs = try { JSONArray(res.body) } catch (e: Exception) { JSONArray() }
                    runsError = null
                } else {
                    runsError = "Tarama raporları okunamadı (${res?.code ?: "bağlantı yok"})."
                }
                val last = IdeaInbox.lastCheck
                setSubtitle(if (last > 0) "Son kontrol ${ago(last)}" else null)
                if (!isFinishing) rerender()
            }
        }
    }

    override fun render() {
        val ideas = IdeaInbox.ideas().reversed()
        val jobs = IdeaInbox.prs().reversed()
        tabs(listOf("Fikirler ${ideas.size}", "Taramalar", "İşler ${jobs.size}"), tab) { tab = it }
        when (tab) {
            0 -> renderIdeas(ideas)
            1 -> renderRuns()
            else -> renderJobs(jobs)
        }
    }

    // ---------- Fikirler ----------

    private fun renderIdeas(all: List<JSONObject>) {
        val labels = listOf("Hepsi", "Yeni", "Konuşuldu", "Görev açıldı", "Eski")
        val keys = listOf(null, "new", "heard", "issue", "old")
        val counts = keys.map { k -> if (k == null) all.size else all.count { status(it) == k } }
        chips(labels.mapIndexed { i, l -> "$l ${counts[i]}" }, filter) { filter = it }
        val list = keys[filter]?.let { k -> all.filter { status(it) == k } } ?: all
        if (list.isEmpty()) {
            empty(if (all.isEmpty()) "Henüz fikir yok. Fikir Avcısı haberleri repolarınla eşleştirdikçe burada birikir." else "Bu süzgeçte fikir yok.")
            return
        }
        list.forEach { i ->
            val c = card(onClick = { startActivity(IdeaDetailActivity.intent(this, i.optString("id"))) })
            c.meta("${score(i)}  ·  ${i.optString("repo").substringAfter('/')}  ·  ${kind(i)}  ·  ${statusLabel(i)}",
                if (status(i) == "new") Palette.ACCENT else Palette.MUTED)
            c.heading(i.optString("title"))
            c.body(i.optString("idea"), maxLines = 3)
            i.optString("news_title").takeIf { it.isNotBlank() }?.let { c.meta("Haber: $it") }
            c.meta("Ayrıntı ›", Palette.ACCENT)
        }
    }

    // ---------- Taramalar ----------

    private fun renderRuns() {
        val arr = runs
        if (arr == null) {
            empty(runsError ?: "Tarama raporları yükleniyor…")
            return
        }
        if (arr.length() == 0) { empty("Henüz tarama yok."); return }
        for (k in arr.length() - 1 downTo 0) {
            val r = arr.getJSONObject(k)
            val ideas = r.optJSONArray("ideas")
            val rej = r.optJSONArray("rejected")
            val c = card()
            c.meta(r.optString("time").take(16).replace('T', ' '))
            c.heading(
                if (ideas != null && ideas.length() > 0) "${ideas.length()} fikir çıktı"
                else if (r.has("ideas")) "Değer bir fikir çıkmadı" else "Tarama"
            )
            val structured = r.has("ideas") || r.has("rejected") || r.has("sources")
            if (!structured) {
                val plain = r.optString("text").lines()
                    .filterNot { l -> listOf("Çalışma:", "Repo kartları", "Haber toplama", "WebFetch", "Değerlendirilen", "seen", "state/").any { l.contains(it) } }
                    .joinToString("\n").trim()
                c.body(plain.ifBlank { "Bu tarama için ayrıntı yok." })
                continue
            }
            r.optString("sources").takeIf { it.isNotBlank() }?.let { c.meta("Baktığı yerler: $it") }
            if (ideas != null) for (j in 0 until ideas.length()) c.body("• " + ideas.getString(j))
            if (rej != null && rej.length() > 0) {
                c.addView(label("Baktı ama eledi (${rej.length()})", 13f, Palette.TEXT, bold = true), lp(top = 10))
                for (j in 0 until rej.length()) {
                    val x = rej.getJSONObject(j)
                    val line = "• ${x.optString("title")}" +
                        (if (x.has("score")) " (${x.optString("score")})" else "") +
                        (x.optString("repo").takeIf { it.isNotBlank() }?.let { " → $it" } ?: "") +
                        ": ${x.optString("reason")}"
                    val tv = c.body(line)
                    tv.textSize = 13f
                    x.optString("url").takeIf { it.startsWith("http") }?.let { url ->
                        tv.setTextColor(Palette.SOFT)
                        tv.setOnClickListener { openUrl(url) }
                    }
                }
            }
        }
    }

    // ---------- Arka plan işleri ----------

    private fun renderJobs(jobs: List<JSONObject>) {
        if (jobs.isEmpty()) { empty("Henüz arka plan işi yok. Bir fikri görüşmede \"yap\" dediğinde burada görünür."); return }
        jobs.forEach { j ->
            val st = when (j.optString("status")) {
                "ready" -> "PR hazır"; "report" -> "Rapor"; "nochange" -> "Değişiklik yok"
                "question" -> if (IdeaInbox.isSealQuestion(j)) "🔒 Mühür sorusu: ajan dosyası değişmiş" else "Sana soru soruyor"; "answered" -> "Cevaplandı, devam ediyor"; "expired" -> "Soru zaman aşımına uğradı"
                else -> "Tamamlanamadı"
            }
            val color = when (j.optString("status")) {
                "ready", "report" -> Palette.OK; "nochange", "answered", "expired" -> Palette.MUTED
                "question" -> if (IdeaInbox.isSealQuestion(j)) Palette.BAD else Palette.ACCENT; else -> Palette.BAD
            }
            val c = card()
            c.meta("${j.optString("created_at").take(16).replace('T', ' ')}  ·  $st" + (if (j.optBoolean("merged")) "  ·  birleştirildi" else ""), color)
            c.heading(j.optString("title"))
            c.body(j.optString("summary"))
            val btns = ArrayList<Pair<String, () -> Unit>>()
            if (j.optString("status") == "question") {
                val opts = IdeaInbox.questionOptions(j)
                c.body("Soru: " + j.optString("question") + (if (opts.isEmpty()) "" else "\nSeçenekler: " + opts.joinToString(" / ")))
                    .setTextColor(Palette.TEXT)
                btns += "Yazarak cevapla" to {
                    startActivity(ChatActivity.intent(this, "\"${j.optString("title")}\" işinin sorusuna cevabım: "))
                }
            }
            j.optString("pr_url").takeIf { it.startsWith("http") }?.let { url -> btns += "PR'ı aç" to { openUrl(url) } }
            j.optString("report_path").takeIf { it.isNotBlank() }?.let { path ->
                btns += "Raporu oku" to { startActivity(ReportActivity.intent(this, path, j.optString("title"))) }
            }
            if (btns.isNotEmpty()) actions(c, *btns.toTypedArray())
        }
    }

    // ---------- yardımcılar ----------

    private fun status(i: JSONObject) = i.optString("status").ifBlank { "new" }

    companion object {
        const val EXTRA_TAB = "tab"

        fun score(i: JSONObject) = String.format(Locale.US, "%.1f", i.optDouble("score"))

        fun kind(i: JSONObject) = when (i.optString("kind")) {
            "rethink" -> "büyük fikir"; "similar" -> "benzer ürün"; "new_project" -> "yeni proje"
            "brainstorm" -> "beyin fırtınası"; else -> "geliştirme"
        }

        fun statusLabel(i: JSONObject) = when (i.optString("status")) {
            "heard" -> "konuşuldu"; "issue" -> "görev açıldı"; "old" -> "eski"; else -> "yeni"
        }

        fun intent(context: Context, tab: Int = 0): Intent =
            Intent(context, IdeasActivity::class.java).putExtra(EXTRA_TAB, tab)
    }
}

/** Tek bir fikrin bütün ayrıntıları: neden şimdi, adımlar, riskler, haber, işlemler. */
class IdeaDetailActivity : Page() {

    override val pageTitle = "Fikir"

    override fun onReady() {
        IdeaInbox.init(this)
    }

    override fun render() {
        val id = intent.getStringExtra(EXTRA_ID).orEmpty()
        val i = IdeaInbox.find(id)
        if (i == null) { empty("Fikir bulunamadı (silinmiş olabilir)."); return }
        setSubtitle(i.optString("repo"))

        val head = card()
        head.meta("${IdeasActivity.score(i)} puan  ·  ${IdeasActivity.kind(i)}  ·  ${IdeasActivity.statusLabel(i)}", Palette.ACCENT)
        head.addView(label(i.optString("title"), 19f, Palette.TEXT, bold = true), lp(top = 4))
        head.body(i.optString("idea"))
        primary(head, "Bunu Claude'la konuşalım") { IdeaInbox.callAbout(i, test = true); toast("Claude arıyor…") }

        i.optString("why_now").takeIf { it.isNotBlank() }?.let { section("Neden şimdi"); card().body(it) }

        i.optJSONArray("steps")?.takeIf { it.length() > 0 }?.let { s ->
            section("Adımlar")
            val c = card()
            for (k in 0 until s.length()) c.body("${k + 1}. ${s.optString(k)}")
        }

        val effort = i.optString("effort")
        val risks = i.optString("risks")
        if (effort.isNotBlank() || risks.isNotBlank()) {
            section("Efor ve riskler")
            val c = card()
            if (effort.isNotBlank()) c.body("Efor: $effort")
            if (risks.isNotBlank()) c.body("Riskler: $risks")
        }

        val news = i.optString("news_title")
        if (news.isNotBlank()) {
            section("Kaynak haber")
            val url = i.optString("news_url")
            val c = card(onClick = if (url.startsWith("http")) ({ openUrl(url) }) else null)
            c.meta(i.optString("news_source"))
            c.heading(news)
            i.optString("news_summary").takeIf { it.isNotBlank() }?.let { c.body(it) }
            if (url.startsWith("http")) c.meta("Haberi aç ›", Palette.ACCENT)
        }

        i.optString("issue_url").takeIf { it.startsWith("http") }?.let { url ->
            section("Görev")
            val c = card(onClick = { openUrl(url) })
            c.heading("GitHub görevi açıldı")
            c.meta(url.substringAfter("github.com/"), Palette.ACCENT)
        }
    }

    companion object {
        private const val EXTRA_ID = "id"
        fun intent(context: Context, id: String): Intent =
            Intent(context, IdeaDetailActivity::class.java).putExtra(EXTRA_ID, id)
    }
}
