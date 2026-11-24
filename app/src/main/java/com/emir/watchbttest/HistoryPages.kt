package com.emir.watchbttest

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import com.emir.watchbttest.notifications.NotificationStore
import com.emir.watchbttest.tools.ActionJournal
import com.emir.watchbttest.tools.ToolRegistry
import com.emir.watchbttest.tools.Undoer
import com.emir.watchbttest.ui.Page
import com.emir.watchbttest.ui.Palette
import kotlin.concurrent.thread

/** Sabah brifingleri: açık/kapalı, şimdi oluştur ve gönderilmiş bütün brifingler. */
class BriefingActivity : Page() {

    override val pageTitle = "Sabah brifingi"
    private var busy = false

    override fun render() {
        val on = Briefing.isEnabled(this)
        setSubtitle(if (on) "Her gün 08:30" else "Kapalı")
        val top = card(stroke = if (on) null else Palette.LINE)
        top.heading(if (on) "Açık · her sabah 08:30" else "Kapalı")
        top.body("Saate sohbet mesajı ve bildirim olarak gelir: bugünün takvimi, gece rüyasının sonucu, gece gelen bildirimler, " +
            "dinlemediğin fikirler, dünkü harcama ve (Posta bağlıysa) yeni staj başvuru cevapları. Claude çağrılmaz, ücretsizdir.")
        primary(top, if (busy) "Hazırlanıyor…" else "Şimdi oluştur ve saate gönder") { now() }
        actions(top, (if (on) "Brifingi kapat" else "Brifingi aç") to {
            Briefing.setEnabled(this, !on)
            rerender()
        })

        val hist = Briefing.history(this)
        section("Geçmiş", "Son 30 brifing")
        if (hist.isEmpty()) { empty("Henüz brifing yok. Yukarıdan bir tane oluşturabilirsin."); return }
        hist.forEach { b ->
            val c = card()
            c.meta("${date(b.optLong("t"), "d MMMM EEEE HH:mm")}  ·  ${ago(b.optLong("t"))}")
            c.body(b.optString("text").replace(". ", ".\n")).setTextColor(Palette.TEXT)
        }
    }

    private fun now() {
        if (busy) return
        busy = true
        rerender()
        val app = applicationContext
        thread(name = "briefing-page") {
            val r = try { Briefing.deliver(app); null } catch (e: Exception) { e.message ?: "hata" }
            main.post {
                busy = false
                if (!isFinishing) {
                    rerender()
                    toast(if (r == null) "Brifing saate gönderildi" else "Brifing hazırlanamadı: $r")
                }
            }
        }
    }
}

/** Kaçırılan bildirimler (son 48 saat, yalnızca telefonda): uygulamaya göre süzülür. */
class NotificationsActivity : Page() {

    override val pageTitle = "Bildirimler"
    private var filter = 0

    override fun onReady() {
        NotificationStore.init(this)
    }

    override fun onResume() {
        super.onResume()
        rerender() // ayarlardan dönünce erişim durumu değişmiş olabilir
    }

    private fun hasAccess(): Boolean =
        Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true

    override fun render() {
        val access = hasAccess()
        val allowed = NotificationStore.allowedPackages()
        val top = card(stroke = if (access) null else Palette.ACCENT)
        top.heading(if (access) "Bildirim erişimi açık" else "Bildirim erişimi kapalı")
        top.body(
            (if (allowed.isEmpty()) "Okunacak uygulama seçilmedi." else "Okunan: " + allowed.joinToString { NotificationStore.KNOWN_APPS[it] ?: it }) +
                "\n\"Ne kaçırdım?\" diye sorunca Claude bunları özetler. Kayıtlar 48 saat telefonda kalır, doğrulama kodları hiç saklanmaz."
        )
        actions(top,
            "Erişim ayarı" to {
                try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                catch (e: Exception) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            },
            "Uygulamaları seç" to { chooseApps() }
        )

        val items = NotificationStore.recent(48)
        val apps = items.map { it.app }.distinct()
        if (filter > apps.size) filter = 0
        section("Son 48 saat", "${items.size} bildirim")
        if (items.isEmpty()) { empty("Kayıtlı bildirim yok."); return }
        chips(listOf("Hepsi ${items.size}") + apps.map { a -> "$a ${items.count { it.app == a }}" }, filter) { filter = it }
        val shown = if (filter == 0) items else items.filter { it.app == apps[filter - 1] }
        shown.forEach { n ->
            val c = card()
            c.meta("${n.app}  ·  ${date(n.time, "d MMM HH:mm")}  ·  ${ago(n.time)}")
            if (n.title.isNotBlank()) c.heading(n.title)
            if (n.text.isNotBlank()) c.body(n.text, maxLines = 6)
        }
    }

    private fun chooseApps() {
        val pkgs = NotificationStore.KNOWN_APPS.keys.toList()
        val checked = pkgs.map { it in NotificationStore.allowedPackages() }.toBooleanArray()
        AlertDialog.Builder(this)
            .setTitle("Okunacak uygulamalar")
            .setMultiChoiceItems(pkgs.map { NotificationStore.KNOWN_APPS[it] }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Kaydet") { _, _ ->
                NotificationStore.setAllowed(pkgs.filterIndexed { i, _ -> checked[i] }.toSet())
                rerender()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }
}

/** Saat: bağlantı, saat uygulaması, gönderilen fotoğraflar (dokun -> yeniden gönder) ve son mesajlar. */
class WatchActivity : Page() {

    override val pageTitle = "Saat"

    private val pickPhoto = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) { PhotoToWatch.send(this, uri); main.postDelayed({ if (!isFinishing) rerender() }, 2500) } }

    private val tick = object : Runnable {
        override fun run() { if (!isFinishing) { setSubtitle(if (WatchLink.isConnected) "Bağlı" else "Bağlı değil"); main.postDelayed(this, 3000) } }
    }

    override fun onResume() {
        super.onResume()
        main.post(tick)
    }

    override fun onPause() {
        main.removeCallbacks(tick)
        super.onPause()
    }

    override fun render() {
        val on = WatchLink.isConnected
        val top = card(stroke = if (on) null else Palette.ACCENT)
        top.addView(label(if (on) "●  Saat bağlı" else "●  Saat bağlı değil", 15f, if (on) Palette.OK else Palette.WARN, bold = true))
        top.body(if (on) "Saatte sohbet, yazma, hızlı cevaplar ve fotoğraf galerisi çalışır."
            else "Saatte ClaudeWatch uygulamasını aç; telefon kendiliğinden bağlanır. Olmazsa \"Yeniden bağlan\".")
        actions(top,
            "Yeniden bağlan" to { WatchLink.connect(this); main.postDelayed({ if (!isFinishing) rerender() }, 3000) },
            "Saat uygulamasını indir" to { WatchAppDownloader.download(this); toast("İndiriliyor… bitince haps klasöründe") }
        )

        val photos = PhotoToWatch.photos(this)
        section("Fotoğraflar", "Saatte \"Fotoğraf\" menüsünde de görünür (son 12). Dokun: saate yeniden gönder.")
        val add = card(onClick = { pickPhoto.launch("image/*") })
        add.addView(label("＋  Galeriden yeni fotoğraf gönder", 15f, Palette.ACCENT, bold = true))
        var row: LinearLayout? = null
        val size = (resources.displayMetrics.widthPixels - dp(32) - dp(16)) / 3
        photos.forEachIndexed { i, (id, file) ->
            if (i % 3 == 0) {
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row = r
                content.addView(r, lp(top = 8))
            }
            val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val img = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                background = round(Palette.CARD, dp(12).toFloat())
                setImageBitmap(thumb(file.path, size))
                setOnClickListener { PhotoToWatch.resend(this@WatchActivity, id) }
                setOnLongClickListener {
                    confirm("Fotoğraf silinsin mi?", PhotoToWatch.label(id), "Sil") { PhotoToWatch.delete(this@WatchActivity, id); rerender() }
                    true
                }
            }
            cell.addView(img, LinearLayout.LayoutParams(size, size))
            cell.addView(label(PhotoToWatch.label(id), 11f, Palette.MUTED))
            row!!.addView(cell, LinearLayout.LayoutParams(size, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i % 3 != 2) marginEnd = dp(8) })
        }
        if (photos.isEmpty()) content.addView(label("Henüz gönderilmiş fotoğraf yok.", 13f, Palette.MUTED), lp(top = 8))
        else content.addView(label("Silmek için basılı tut.", 12f, Palette.MUTED), lp(top = 6))

        val msgs = WatchLink.recent()
        section("Saate giden son mesajlar", "Saat uygulaması açılınca bunlar sohbet ekranına gelir.")
        if (msgs.isEmpty()) { empty("Bu oturumda henüz mesaj yok."); return }
        msgs.reversed().forEach { (kind, text) ->
            val c = card()
            c.meta(if (kind == 'U') "Emir" else "Claude", if (kind == 'U') Palette.MUTED else Palette.ACCENT)
            c.body(text, maxLines = 8)
        }
    }

    private fun thumb(path: String, target: Int) = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= target && o.outHeight / (s * 2) >= target) s *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })
    } catch (e: Exception) {
        null
    }
}

/** Bir Fikir Avcısı raporu (özel repodan telefondaki anahtarla okunur). */
class ReportActivity : Page() {

    override val pageTitle: String get() = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Rapor" }
    private var body: String? = null

    override fun onReady() {
        setSubtitle("Fikir Avcısı raporu")
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        thread {
            val text = try {
                val res = com.emir.watchbttest.ideas.GitHub.request("GET", "/repos/${Config.SCOUT_REPO}/contents/$path", raw = true)
                if (res.ok) plain(res.body) else "Rapor okunamadı (${res.code})."
            } catch (e: Exception) {
                "Rapor okunamadı: ${e.message}"
            }
            main.post { body = text; if (!isFinishing) rerender() }
        }
    }

    override fun render() {
        val text = body
        if (text == null) { empty("Yükleniyor…"); return }
        // Başlıkları ayrı kartlara böl: okunması kolay olsun
        val blocks = ArrayList<Pair<String?, StringBuilder>>()
        text.lines().forEach { l ->
            if (l.startsWith("§")) blocks += l.removePrefix("§").trim() to StringBuilder()
            else {
                if (blocks.isEmpty()) blocks += null to StringBuilder()
                blocks.last().second.append(l).append('\n')
            }
        }
        blocks.forEach { (h, b) ->
            if (h == null && b.isBlank()) return@forEach
            val c = card()
            if (h != null) c.heading(h)
            if (b.isNotBlank()) c.body(b.toString().trim()).setTextIsSelectable(true)
        }
    }

    /** Markdown'ı sadeleştirir; başlıklar "§" ile işaretlenir. */
    private fun plain(md: String) = md.lines().joinToString("\n") { l ->
        if (Regex("^#{1,6}\\s").containsMatchIn(l)) "§" + l.replace(Regex("^#{1,6}\\s*"), "")
        else l.replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("^\\s*[-*]\\s+"), "• ")
    }.trim()

    companion object {
        private const val EXTRA_PATH = "path"
        private const val EXTRA_TITLE = "title"

        fun intent(context: android.content.Context, path: String, title: String): Intent =
            Intent(context, ReportActivity::class.java).putExtra(EXTRA_PATH, path).putExtra(EXTRA_TITLE, title)
    }
}

/** Jarvis'in yaptığı değişiklikler (son 7 gün): her satırda "Geri al" düğmesi. */
class JarvisActionsActivity : Page() {

    override val pageTitle = "Jarvis'in yaptıkları"
    private var busy = false

    override fun onReady() {
        VoiceSession.init(this) // araç listesi (geri alma bilgisi araçta) hazır olsun
        setSubtitle("Son 7 gün")
    }

    override fun onResume() {
        super.onResume()
        rerender()
    }

    override fun render() {
        val journal = ActionJournal.init(this)
        val top = card()
        top.body(
            "Jarvis takvime etkinlik eklediğinde ya da sildiğinde, not dosyalarını, panonu değiştirdiğinde ve bir işi devrettiğinde burada görünür. " +
                "Sesle de söyleyebilirsin: \"son yaptığını geri al\", \"bugün neyi değiştirdin\". Kayıtlar 7 gün telefonda kalır; " +
                "not dosyası silince ya da \"unut\" deyince ilgili eski kayıtlar da silinir."
        )
        val list = journal.entries().asReversed()
        section("Değişiklikler", "${list.size} kayıt")
        if (list.isEmpty()) { empty("Jarvis henüz bir şeyi değiştirmedi."); return }
        list.forEach { e ->
            val c = card()
            c.meta("${date(e.time)}  ·  ${ago(e.time)}  ·  ${Undoer.status(e)}")
            c.heading(e.summary)
            if (e.pending) {
                actions(c, "Geri al" to {
                    confirm("Geri alınsın mı?", e.summary, "Geri al") { undo(journal, e) }
                })
            }
        }
    }

    private fun undo(journal: ActionJournal, e: ActionJournal.Entry) {
        if (busy) return
        busy = true
        thread {
            val r = Undoer.undo(journal, ToolRegistry.current, e)
            main.post {
                busy = false
                if (!isFinishing) { rerender(); info(if (r.done) "Geri alındı" else "Geri alınamadı", r.message) }
            }
        }
    }
}
