package com.emir.watchbttest

import android.content.Context
import android.content.Intent
import com.emir.watchbttest.tools.MemoryTool
import com.emir.watchbttest.ui.Page
import com.emir.watchbttest.ui.Palette
import kotlin.concurrent.thread

/**
 * Hafıza: Claude'un kalıcı bilgileri, görüşme notları, rüya geçmişi (her turun ne yaptığı, geri
 * alınabilir) ve not dosyaları. Hepsi yalnızca bu telefonda durur.
 */
class MemoryActivity : Page() {

    override val pageTitle = "Hafıza"

    private var tab = 0
    private var dreaming = false
    private lateinit var files: MemoryTool

    override fun onReady() {
        Memory.init(this)
        Usage.init(this)
        files = MemoryTool.init(this)
        tab = intent.getIntExtra(EXTRA_TAB, 0)
    }

    override fun render() {
        val facts = Memory.factEntries()
        val notes = Memory.noteList()
        setSubtitle("${facts.size} bilgi · ${notes.size} not · yalnızca bu telefonda")
        tabs(listOf("Bilgiler", "Notlar", "Rüyalar", "Dosyalar", "Kurallar"), tab) { tab = it }
        when (tab) {
            0 -> renderFacts(facts)
            1 -> { renderNotes(notes); renderLearned(); renderLessons() }
            2 -> renderDreams()
            4 -> renderRules()
            else -> renderFiles()
        }
    }

    // ---------- Kalıcı bilgiler ----------

    private fun renderFacts(facts: List<Memory.Entry>) {
        content.addView(label("Claude'un senin hakkında kalıcı olarak bildikleri. Görüşmelerde kullanır; gece rüyasında düzenlenir. " +
            "Yanlış olanı silebilirsin.", 13f, Palette.MUTED), lp(top = 12))
        if (facts.isEmpty()) { empty("Henüz kalıcı bilgi yok."); return }
        facts.reversed().forEach { e ->
            val c = card()
            c.meta("Eklendi ${date(e.created, "d MMM yyyy")}  ·  son kullanım ${ago(e.lastUsed)}")
            c.body(e.text).setTextColor(Palette.TEXT)
            actions(c, "Sil" to {
                confirm("Bilgi silinsin mi?", e.text, "Sil") {
                    Memory.replaceAll(Memory.factEntries().map { it.text }.filter { it != e.text }, Memory.noteList())
                    rerender()
                }
            })
        }
    }

    // ---------- Görüşme notları ----------

    private fun renderNotes(notes: List<String>) {
        content.addView(label("Her sesli ya da yazılı görüşmeden sonra çıkarılan kısa özetler (en fazla 25, en yenisi üstte).", 13f, Palette.MUTED), lp(top = 12))
        if (notes.isEmpty()) empty("Henüz görüşme notu yok.")
        notes.reversed().forEach { n ->
            val c = card()
            val when_ = n.substringAfter('[', "").substringBefore(']', "")
            if (when_.isNotBlank() && n.startsWith("[")) {
                c.meta(when_)
                c.body(n.substringAfter("] ").split(" · ").joinToString("\n") { "• $it" })
            } else {
                c.body(n)
            }
            actions(c, "Sil" to {
                confirm("Not silinsin mi?", n.take(200), "Sil") {
                    Memory.replaceAll(Memory.factEntries().map { it.text }, Memory.noteList().filter { it != n })
                    rerender()
                }
            })
        }
    }

    private fun renderLearned() {
        val learned = Memory.learnedList()
        if (learned.isEmpty()) return
        section("Sana anlatılan işler", "Claude'un bir işi sesli anlattıktan sonra tuttuğu kayıt; sonra \"hatırlıyor musun\" diye sorar.")
        learned.reversed().forEach { l ->
            val c = card()
            if (l.startsWith("[")) { c.meta(l.substringAfter('[').substringBefore(']')); c.body(l.substringAfter("] ")) } else c.body(l)
        }
    }

    private fun renderLessons() {
        val lessons = Memory.lessons()
        if (lessons.isEmpty()) return
        section("Devrettiğin işlerden dersler", "Biten bir işi anlatırken sorulan \"kod neden böyle yazıldı\" sorusu, cevabın ve çıkan ders.")
        lessons.reversed().forEach { o ->
            val c = card()
            c.meta(listOf(date(o.optLong("t")), o.optString("job")).filter { it.isNotBlank() }.joinToString("  ·  "))
            c.body("Soru: ${o.optString("q")}\nCevabın: ${o.optString("a")}\nDers: ${o.optString("l")}")
            actions(c, "Sil" to {
                confirm("Ders silinsin mi?", o.optString("l"), "Sil") {
                    Memory.removeLesson(o.optLong("t"))
                    rerender()
                }
            })
        }
    }

    // ---------- Rüyalar ----------

    private fun renderDreams() {
        val top = card()
        top.heading("Gece hafıza turu")
        top.body("Her gece 03:00 civarı Claude günün konuşmalarını okur; yeni bilgileri ekler, eskiyenleri siler, " +
            "çelişkileri işaretler. Sonuç sabah saate de gelir. ${Dream.pendingCount()} döküm sıradaki turu bekliyor.")
        primary(top, if (dreaming) "Rüya görülüyor…" else "Şimdi rüya gör") { dreamNow() }.apply { alpha = if (dreaming) 0.5f else 1f }
        actions(top, "Son rüyayı geri al" to {
            confirm("Son rüyayı geri al?", "Son turun eklediği, değiştirdiği ve sildiği her şey eski haline döner.", "Geri al") {
                val n = Dream.undoLast()
                toast(if (n == 0) "Geri alınacak değişiklik yok" else "$n değişiklik geri alındı")
                rerender()
            }
        })

        // Tur geçmişi ile değişiklik günlüğünü zamana göre eşleştir
        val runs = Dream.runHistory()
        val changes = Dream.changeLog()
        section("Geçmiş", "Her tur; değişiklik yaptıysa ayrıntısı altında.")
        if (runs.isEmpty() && changes.isEmpty()) { empty("Henüz rüya görülmedi."); return }

        val used = HashSet<Int>()
        runs.forEach { r ->
            val t = r.optLong("t")
            val c = card()
            val changed = r.optBoolean("changed")
            val err = r.optString("msg").startsWith("Hata")
            c.meta("${date(t)}  ·  ${ago(t)}", if (err) Palette.BAD else if (changed) Palette.ACCENT else Palette.MUTED)
            c.body(r.optString("msg")).setTextColor(Palette.TEXT)
            // Bu turun değişiklik kaydı: tur bitişinden kısa süre önce yazılır
            val idx = changes.indices.firstOrNull { it !in used && kotlin.math.abs(changes[it].optLong("time") - t) < 120_000 }
            if (idx != null) { used += idx; ops(c, changes[idx]) }
        }
        // Tur geçmişi tutulmadan önceki eski kayıtlar
        changes.indices.filter { it !in used }.forEach { i ->
            val e = changes[i]
            val c = card()
            c.meta(date(e.optLong("time")))
            ops(c, e)
        }
    }

    private fun ops(c: android.widget.LinearLayout, entry: org.json.JSONObject) {
        val ops = entry.optJSONArray("ops") ?: return
        if (entry.optBoolean("undone")) c.meta("Bu turun değişiklikleri geri alındı", Palette.WARN)
        for (k in 0 until ops.length()) {
            val o = ops.getJSONObject(k)
            val what = if (o.optString("kind") == "N") "not" else "bilgi"
            val line = when (o.optString("op")) {
                "ekle" -> "＋ Yeni $what: ${o.optString("after")}"
                "guncelle" -> "✎ Güncellendi: ${o.optString("before").take(120)}\n   → ${o.optString("after")}"
                "sil" -> "－ Silindi: ${o.optString("before").take(160)}" + (o.optString("neden").takeIf { it.isNotBlank() }?.let { "\n   neden: $it" } ?: "")
                else -> o.toString()
            }
            c.body(line).textSize = 13f
        }
    }

    private fun dreamNow() {
        if (dreaming) return
        dreaming = true
        rerender()
        val app = applicationContext
        thread(name = "dream-page") {
            val (title, msg) = try {
                val r = Dream.run(app, VoiceSession.client(app), force = true)
                (if (r.changed) "Rüya tamam" else "Rüya bitti") to r.message
            } catch (e: Exception) {
                "Rüya görülemedi" to "Claude'a ulaşılamadı ya da cevap okunamadı.\n\n${e.message ?: e.javaClass.simpleName}"
            }
            AppLog.log("Rüya: $msg")
            main.post {
                dreaming = false
                if (!isFinishing) { rerender(); info(title, msg) }
            }
        }
    }

    // ---------- Kurallar ve yanlış anladım defteri ----------

    private fun renderRules() {
        val book = com.emir.watchbttest.learning.RuleBook.get(this)
        val log = com.emir.watchbttest.learning.MisunderstandingLog.get(this)
        val pending = book.pending()
        val approved = book.approved()
        content.addView(label("Jarvis seni yanlış anladığında (\"geri al\" ya da \"bunu yanlış anladın\") not düşer. Gece turu en az iki kayıtta ortak " +
            "örüntü görürse en fazla 3 kısa kural önerir. Önerilenler sen onaylayana kadar devreye girmez; en fazla " +
            "${com.emir.watchbttest.learning.RuleBook.MAX_APPROVED} onaylı kural tutulur.", 13f, Palette.MUTED), lp(top = 12))

        section("Onay bekliyor", "Sabah brifinginde sorulur; \"kalsın\" ya da \"sil\" diyerek de yönetebilirsin.")
        if (pending.isEmpty()) empty("Onay bekleyen kural yok.")
        pending.forEach { r ->
            val c = card()
            c.meta("Onay bekliyor", Palette.WARN)
            c.body(r.text).setTextColor(Palette.TEXT)
            actions(c,
                "Kalsın" to {
                    try { book.approve(r.no); toast("Kural devrede") } catch (e: com.emir.watchbttest.learning.RuleBook.LimitReached) { toast(e.message ?: "Sınır dolu") }
                    rerender()
                },
                "Sil" to { book.remove(r.no, onlyPending = true); rerender() }
            )
        }

        section("Onaylı kurallar", "Jarvis her görüşmede bunları bilir.")
        if (approved.isEmpty()) empty("Henüz onaylı kural yok.")
        approved.forEach { r ->
            val c = card()
            c.meta("Devrede", Palette.ACCENT)
            c.body(r.text).setTextColor(Palette.TEXT)
            actions(c, "Sil" to { confirm("Kural silinsin mi?", r.text, "Sil") { book.remove(r.no); rerender() } })
        }

        val entries = log.all().reversed()
        section("Yanlış anladım defteri", "Son 7 günün kayıtları; yalnızca bu telefonda.")
        if (entries.isEmpty()) empty("Kayıt yok.")
        entries.forEach { e ->
            val c = card()
            c.meta("${date(e.time)}  ·  ${com.emir.watchbttest.learning.MisunderstandingLog.triggerLabel(e.trigger)}" + if (e.learned) "  ·  işlendi" else "")
            c.body(listOf(
                e.request.takeIf { it.isNotBlank() }?.let { "İstek: $it" },
                e.tool.takeIf { it.isNotBlank() }?.let { "Araç: $it" },
                e.correction.takeIf { it.isNotBlank() }?.let { "Düzeltme: $it" },
            ).filterNotNull().joinToString("\n"))
            actions(c, "Sil" to { log.delete(e.id); rerender() })
        }
        if (entries.isNotEmpty() || book.all().isNotEmpty()) {
            val c = card()
            actions(c,
                "Defteri temizle" to { confirm("Defter temizlensin mi?", "Bütün yanlış anladım kayıtları silinir (kurallar kalır).", "Temizle") { log.clear(); rerender() } },
                "Bütün kuralları sil" to { confirm("Bütün kurallar silinsin mi?", "Onaylı ve onay bekleyen kuralların hepsi silinir.", "Hepsini sil") { book.clear(); rerender() } }
            )
        }
    }

    // ---------- Not dosyaları ----------

    private fun renderFiles() {
        val list = files.listFiles()
        val total = list.sumOf { it.second }
        content.addView(label("Claude'un görüşmelerde kendi tuttuğu not dosyaları. ${list.size} dosya, " +
            "${total / 1000.0} KB (sınır ${MemoryTool.MAX_TOTAL_BYTES / 1000} KB).", 13f, Palette.MUTED), lp(top = 12))
        if (list.isEmpty()) { empty("Henüz not dosyası yok."); return }
        list.forEach { (path, size) ->
            val c = card()
            c.meta("$size bayt")
            c.heading(path)
            c.body((files.readFile(path) ?: "").take(1500)).setTextIsSelectable(true)
            actions(c, "Sil" to { confirm("Dosya silinsin mi?", path, "Sil") { files.deleteFile(path); rerender() } })
        }
        val c = card()
        actions(c, "Bütün dosyaları sil" to {
            confirm("Bütün not dosyaları silinsin mi?", "Bu geri alınamaz.", "Hepsini sil") { files.deleteAll(); rerender() }
        })
    }

    companion object {
        private const val EXTRA_TAB = "tab"
        const val TAB_DREAMS = 2
        const val TAB_RULES = 4
        fun intent(context: Context, tab: Int = 0): Intent = Intent(context, MemoryActivity::class.java).putExtra(EXTRA_TAB, tab)
    }
}
