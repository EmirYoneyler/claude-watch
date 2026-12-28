package com.emir.watchbttest

import com.emir.watchbttest.ideas.IdeaInbox
import com.emir.watchbttest.ui.Page
import com.emir.watchbttest.ui.Palette
import kotlin.concurrent.thread

/** Proje Fabrikası: gece kurulacak sıfırdan projeler sırası, kurulanlar ve açma/kapama. */
class FactoryPage : Page() {

    override val pageTitle = "Proje Fabrikası"
    private var busy = false

    override fun onReady() {
        IdeaInbox.init(this)
        Keys.init(this)
    }

    override fun onResume() {
        super.onResume()
        rerender()
    }

    override fun render() {
        val on = ProjectFactory.isEnabled(this)
        setSubtitle(if (on) "Her gece 02:20'de bir proje" else "Kapalı")
        val top = card(stroke = if (on) Palette.ACCENT else null)
        top.heading(if (on) "Açık: her gece bir sıfırdan proje kurulur" else "Kapalı")
        top.body("Claude aboneliğin gece boşta kalmasın diye Fikir Avcısı'nın bulduğu sıfırdan proje fikirlerinden en iyisi seçilir, " +
            "GitHub'da ÖZEL bir repo açılır ve Claude Code ilk çalışan sürümü kurar (testler, CI, İngilizce README). Sabah haber gelir. " +
            "Beğenirsen repoyu herkese aç, CV'ne ekle; beğenmezsen silersin. Başka bir iş çalışıyorsa o gece bekler.")
        primary(top, if (busy) "Kuruluyor…" else "Şimdi sıradakini kur") { build(null) }
        actions(top, (if (on) "Fabrikayı kapat" else "Fabrikayı aç") to { ProjectFactory.setEnabled(this, !on); rerender() })

        val q = ProjectFactory.queue(this)
        section("Sıradakiler", "${q.size} fikir · en üstteki bu gece kurulur")
        if (q.isEmpty()) empty("Sırada fikir yok. Fikir Avcısı günde üç kez tarıyor; yeni sıfırdan proje fikirleri buraya düşer.")
        q.take(12).forEachIndexed { i, idea ->
            val c = card(stroke = if (i == 0) Palette.ACCENT else null)
            c.meta("${if (i == 0) "Bu gece  ·  " else ""}${IdeasActivity.score(idea)} puan  ·  ${idea.optString("created_at").take(10)}  ·  repo: ${ProjectFactory.repoName(idea)}",
                if (i == 0) Palette.ACCENT else Palette.MUTED)
            c.heading(idea.optString("title"))
            c.body(idea.optString("idea"), maxLines = 4)
            idea.optString("cv_value").takeIf { it.isNotBlank() }?.let { c.meta("CV: $it") }
            actions(c,
                "Şimdi kur" to { build(idea.optString("id")) },
                "Ayrıntı" to { startActivity(IdeaDetailActivity.intent(this, idea.optString("id"))) },
                "Atla" to { ProjectFactory.skip(this, idea.optString("id")); rerender() }
            )
        }

        val h = ProjectFactory.history(this)
        section("Kurulanlar", "${h.size} kayıt")
        if (h.isEmpty()) empty("Henüz proje kurulmadı.")
        h.forEach { e ->
            val c = card(onClick = if (e.optBoolean("ok")) ({ openUrl("https://github.com/${e.optString("repo")}") }) else null)
            c.meta("${date(e.optLong("t"))}  ·  ${if (e.optBoolean("ok")) "kuruluyor / kuruldu" else "olmadı"}",
                if (e.optBoolean("ok")) Palette.OK else Palette.BAD)
            c.heading(e.optString("title"))
            c.body(e.optString("msg"))
            if (e.optBoolean("ok")) c.meta("${e.optString("repo")} ›", Palette.ACCENT)
        }

        val skipped = ProjectFactory.skippedIdeas(this)
        if (skipped.isNotEmpty()) {
            section("Atlananlar")
            skipped.takeLast(8).reversed().forEach { idea ->
                val c = card()
                c.heading(idea.optString("title"))
                actions(c, "Sıraya geri al" to { ProjectFactory.unskip(this, idea.optString("id")); rerender() })
            }
        }
    }

    private fun build(id: String?) {
        if (busy) return
        busy = true
        rerender()
        val app = applicationContext
        thread(name = "factory-now") {
            val msg = try { ProjectFactory.buildNext(app, id) } catch (e: Exception) { "Hata: ${e.message}" }
            AppLog.log("Proje Fabrikası: $msg")
            main.post { busy = false; if (!isFinishing) { rerender(); info("Proje Fabrikası", msg) } }
        }
    }
}
