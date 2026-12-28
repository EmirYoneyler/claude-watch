package com.emir.watchbttest

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.emir.watchbttest.ideas.IdeaInbox
import com.emir.watchbttest.notifications.NotificationStore
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Ana ekran: koyu, kart tabanlı arayüz (saatteki turuncu vurgu rengiyle aynı).
 * Asıl iş arka planda (AssistantService, VoiceSession, FakeCallService) yapılır.
 *
 * Elle başlatılan işlerin sonucu artık gizli günlükte kaybolmuyor: altta beliren bir şeritte
 * son olay birkaç saniye görünür; rüya gibi uzun işler sonuç penceresi açar.
 */
class MainActivity : AppCompatActivity() {

    /** Galeriden fotoğraf seç -> saate gönder */
    private val pickPhoto = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) PhotoToWatch.send(this, uri) }

    private val main = Handler(Looper.getMainLooper())
    private val trTR = Locale("tr", "TR")

    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var toast: TextView
    private lateinit var greetView: TextView
    private lateinit var chipWatch: TextView
    private lateinit var chipCall: TextView
    private lateinit var setupCard: LinearLayout
    private lateinit var setupRows: LinearLayout
    private lateinit var watchInfo: TextView
    private lateinit var memoryInfo: TextView
    private lateinit var dreamInfo: TextView
    private lateinit var dreamButton: TextView
    private lateinit var ideaInfo: TextView
    private lateinit var notifInfo: TextView
    private lateinit var costToday: TextView
    private lateinit var costMonth: TextView
    private lateinit var costLast: TextView
    private lateinit var briefInfo: TextView
    private lateinit var briefToggle: TextView
    private lateinit var panelInfo: TextView
    private lateinit var ideaList: LinearLayout
    private lateinit var convList: LinearLayout

    private var dreaming = false
    private var lastPreviewKey = ""
    private val hideToast = Runnable { toast.animate().alpha(0f).setDuration(250).withEndAction { toast.visibility = View.GONE } }
    private val periodic = object : Runnable {
        override fun run() {
            refreshStatus()
            main.postDelayed(this, 5_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        Notifier.createChannels(this)
        VoiceSession.init(this)
        WatchLink.init(this)
        IdeaInbox.init(this)
        Memory.init(this)
        NotificationStore.init(this)
        Usage.init(this)
        Conversations.init(this)

        setContentView(buildUi())
        requestRuntimePermissions()
        AssistantService.start(this)
        DreamWorker.schedule(this)
        com.emir.watchbttest.prep.PrepWorker.schedule(this)
        BriefingWorker.schedule(this)
        FactoryWorker.schedule(this)
        com.emir.watchbttest.widgets.Panel.schedule(this)
        com.emir.watchbttest.hands.HandWorker.schedule(this)
        if (intent?.getBooleanExtra(EXTRA_UPDATE, false) == true) Updater.checkAndInstall(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_UPDATE, false)) Updater.checkAndInstall(this)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        logView.text = AppLog.all().joinToString("\n")
        logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        AppLog.listener = { line ->
            logView.append("\n$line")
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
            showToast(line.substringAfter("  "))
            refreshStatus()
        }
        main.postDelayed(periodic, 5_000)
    }

    override fun onPause() {
        AppLog.listener = null
        main.removeCallbacks(periodic)
        super.onPause()
    }

    // ---------- Arayüz ----------

    private fun buildUi(): View {
        val frame = FrameLayout(this).apply { setBackgroundColor(BG) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(28), dp(18), dp(96))
        }

        // Başlık
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "✦"
            textSize = 30f
            setTextColor(ACCENT)
            setPadding(0, 0, dp(10), 0)
        })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(TextView(this).apply {
            text = "Claude Watch"
            textSize = 24f
            setTextColor(TEXT)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        })
        greetView = TextView(this).apply { textSize = 14f; setTextColor(MUTED) }
        titles.addView(greetView)
        head.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(TextView(this).apply {
            text = "v${BuildConfig.VERSION_CODE}"
            textSize = 12f
            setTextColor(MUTED)
            background = round(CARD, dp(10).toFloat())
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        root.addView(head)

        // Durum çipleri
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(16), 0, dp(4)) }
        chipWatch = chip()
        chipCall = chip()
        chips.addView(chipWatch, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        chips.addView(chipCall, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(chips)

        // Eksik kurulum adımları (hepsi tamamsa gizlenir)
        setupCard = card(root, "Kurulum", null)
        setupRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setupCard.addView(setupRows)

        // Ana işlemler
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val r2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        tile(r1, "📞", "Claude'u ara", "Sesli konuş", true) {
            if (!CallControl.startClaudeCall(this)) toastNow("Arama başlatılamadı: kurulum adımlarına bak.")
        }
        tile(r1, "💬", "Yaz", "Sessiz mod", false) { startActivity(Intent(this, ChatActivity::class.java)) }
        tile(r2, "🖼", "Saate foto", "Galeriden seç", false) { pickPhoto.launch("image/*") }
        tile(r2, "💡", "Fikirler", "Taramalar", false) { startActivity(Intent(this, IdeasActivity::class.java)) }
        val r3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        val r4 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        tile(r3, "✨", "Yetenekler", "Claude neler yapar", false) { startActivity(Intent(this, SkillsActivity::class.java)) }
        tile(r3, "🎓", "Bilek hocası", "Dersler, sınav", false) { startActivity(Intent(this, StudyActivity::class.java)) }
        tile(r4, "🔖", "Kaydedilenler", "Paylaş → Jarvis", false) { startActivity(Intent(this, SavedActivity::class.java)) }
        tile(r4, "📌", "Pano", "Ana ekran widget'ı", false) { startActivity(Intent(this, PanelActivity::class.java)) }
        grid.addView(r1)
        grid.addView(r2)
        val rF = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        tile(rF, "🏭", "Proje Fabrikası", "Her gece sıfırdan bir CV projesi kurar · sıra ve kurulanlar", false) {
            startActivity(Intent(this, FactoryPage::class.java))
        }
        grid.addView(rF)
        grid.addView(r3)
        val r5 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        tile(r5, "🎯", "Staj ilanları", "Youthall · LinkedIn uyarısı", false) { startActivity(Intent(this, InternshipsActivity::class.java)) }
        tile(r5, "↩️", "Jarvis'in yaptıkları", "Değişiklikler · geri al", false) { startActivity(Intent(this, JarvisActionsActivity::class.java)) }
        val r6 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        tile(r6, "✉️", "Posta", "Gmail · salt okunur", false) { startActivity(Intent(this, MailActivity::class.java)) }
        tile(r6, "⌨️", "Jarvis klavyesi", "Her uygulamada sesle yaz", false) { startActivity(Intent(this, KeyboardActivity::class.java)) }
        val r7 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        tile(r7, "💳", "Harcama defteri", "Bildirimlere göre · sil", false) { startActivity(Intent(this, SpendActivity::class.java)) }
        tile(r7, "🖐", "Ellerim", "Jarvis'in yazdığı yetenekler", false) { startActivity(Intent(this, HandsActivity::class.java)) }
        val r8 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        tile(r8, "📄", "Belgeler", "Excel · Downloads/Jarvis", false) { startActivity(Intent(this, DocsActivity::class.java)) }
        tile(r8, "🤝", "Söz defteri", "Verdiğin sözler", false) { startActivity(Intent(this, SozActivity::class.java)) }
        val r9 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        tile(r9, "🌐", "Web eli", "Siteye girer · ekran görüntüsü", false) { startActivity(Intent(this, WebActivity::class.java)) }
        tile(r9, "🌙", "Yarına hazırlık", "Akşam 20:00 · eksik var mı", false) { startActivity(Intent(this, PrepActivity::class.java)) }
        val r10 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        tile(r10, "📎", "Dosyalar", "Jarvis'e dosya ekle · sil", false) { startActivity(Intent(this, FilesActivity::class.java)) }
        tile(r10, "🎙", "Canlı ses", "Deneme · anında cevap, sözü kesilir", false) { startActivity(Intent(this, LiveVoicePage::class.java)) }
        val r11 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        tile(r11, "📡", "Olay kapısı", "Servisler haber verir · kurallar", false) { startActivity(Intent(this, com.emir.watchbttest.events.EventsActivity::class.java)) }
        tile(r11, "🔑", "Anahtarlar", "Claude · GitHub · telefonda kalır", false) { startActivity(Intent(this, KeysPage::class.java)) }
        grid.addView(r4)
        grid.addView(r5)
        grid.addView(r6)
        grid.addView(r7)
        grid.addView(r8)
        grid.addView(r9)
        grid.addView(r10)
        grid.addView(r11)
        root.addView(grid)

        // Kullanım ve maliyet
        val use = card(root, "💰  Kullanım", null) { startActivity(Intent(this, UsageActivity::class.java)) }
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        costToday = statBox(stats, "Bugün")
        costMonth = statBox(stats, "Bu ay")
        use.addView(stats)
        costLast = info(use)
        actions(use,
            "Tüm görüşmeler" to { startActivity(Intent(this, UsageActivity::class.java)) },
            "Günlük sınır" to { chooseBudget() }
        )

        // Jarvis panosu (telefon ana ekran widget'ı)
        val panel = card(root, "📌  Jarvis panosu",
            "Telefonunun ana ekranında duran canlı pano (saatte değil). İçini sesle ya da yazıyla kurarsın: " +
                "\"ana ekranıma vize geri sayımını, sıradaki dersimi ve işimin durumunu koy\".") {
            startActivity(Intent(this, PanelActivity::class.java))
        }
        panelInfo = info(panel)
        actions(panel,
            "Ana ekrana ekle" to {
                if (com.emir.watchbttest.widgets.Panel.requestPin(applicationContext)) {
                    toastNow("Açılan pencerede \"Ekle\"ye bas; pano ana ekrana gelir.")
                } else {
                    AlertDialog.Builder(this).setTitle("Elle ekleme")
                        .setMessage("Telefonun ana ekranında boş bir yere uzun bas → Widget'lar → listede \"Claude Watch\" → " +
                            "\"Jarvis panosu\"nu sürükleyip bırak.\n\nXiaomi'de: ana ekranda iki parmakla sıkıştır ya da uzun bas → Widget'lar.")
                        .setPositiveButton("Tamam", null).show()
                }
            },
            "Panoyu düzenle" to { startActivity(Intent(this, PanelActivity::class.java)) }
        )

        // Sabah brifingi
        val brief = card(root, "☀️  Sabah brifingi",
            "Her sabah 08:30'da saate ve bildirime: bugünün takvimi, gece rüyasının sonucu, kaçan bildirimler, yeni fikirler, dünkü harcama. Claude çağrılmaz, ücretsizdir.") {
            startActivity(Intent(this, BriefingActivity::class.java))
        }
        briefInfo = info(brief)
        val briefRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        briefRow.addView(buttonView("Şimdi göster", BTN, TEXT) { briefNow() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        briefToggle = buttonView("", BTN, TEXT) {
            Briefing.setEnabled(this, !Briefing.isEnabled(this))
            toastNow(if (Briefing.isEnabled(this)) "Sabah brifingi açıldı (08:30)." else "Sabah brifingi kapatıldı.")
        }
        briefRow.addView(briefToggle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        brief.addView(briefRow)

        // Saat
        val watch = card(root, "⌚  Saat", null) { startActivity(Intent(this, WatchActivity::class.java)) }
        watchInfo = info(watch)
        actions(watch,
            "Yeniden bağlan" to { WatchLink.connect(this) },
            "Saat uygulamasını indir" to { WatchAppDownloader.download(this) }
        )

        // Hafıza ve rüya
        val mem = card(root, "🌙  Hafıza ve rüya",
            "Her gece 03:00 civarı Claude günün konuşmalarını okuyup hafızayı düzenler: yeni bilgileri ekler, eskiyenleri siler, çelişkileri işaretler.") { startActivity(MemoryActivity.intent(this)) }
        memoryInfo = info(mem)
        dreamInfo = info(mem)
        dreamButton = primaryButton(mem, "Şimdi rüya gör") { dreamNow() }
        actions(mem,
            "Rüya geçmişi" to { startActivity(MemoryActivity.intent(this, MemoryActivity.TAB_DREAMS)) },
            "Kurallar" to { startActivity(MemoryActivity.intent(this, MemoryActivity.TAB_RULES)) },
            "Son rüyayı geri al" to { confirmUndo() }
        )

        // Görüşme geçmişi
        val conv = card(root, "🗂  Görüşme geçmişi", "Biten her sesli görüşme ve yazışma; yalnızca bu telefonda.") {
            startActivity(Intent(this, ConversationsActivity::class.java))
        }
        convList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        conv.addView(convList)

        // Fikir avcısı
        val idea = card(root, "💡  Fikir Avcısı", null) { startActivity(IdeasActivity.intent(this)) }
        ideaInfo = info(idea)
        ideaList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        idea.addView(ideaList)
        actions(idea,
            "Şimdi kontrol et" to { IdeaInbox.checkNow(this); toastNow("Fikir kutusu kontrol ediliyor…") },
            "Son fikri anlat" to {
                val last = IdeaInbox.ideas().lastOrNull()
                if (last == null) toastNow("Henüz fikir yok. Önce kutuyu kontrol et.")
                else IdeaInbox.callAbout(last, test = true)
            }
        )

        // Bildirimler
        val notif = card(root, "🔔  Bildirimler", "\"Ne kaçırdım?\" diye sorduğunda okunur. Kayıtlar yalnızca telefonda kalır, doğrulama kodları saklanmaz.") {
            startActivity(Intent(this, NotificationsActivity::class.java))
        }
        notifInfo = info(notif)
        actions(notif,
            "Bildirim erişimi" to { openNotificationAccess() },
            "Uygulamaları seç" to { chooseNotificationApps() }
        )

        // Ses
        val voice = card(root, "🔊  Ses", null)
        actions(voice,
            "Sesi değiştir" to { VoiceSession.nextVoice() },
            "Konuşma hızı" to { VoiceSession.nextRate() }
        )
        actions(voice, "Telefonun sesi gitti mi? Düzelt" to { VoiceSession.fixStuckAudio(this); toastNow("Ses ayarları sıfırlandı.") })

        // Güncelleme
        val upd = card(root, "⬆️  Güncelleme", "Telefon uygulaması: sürüm ${BuildConfig.VERSION_CODE}")
        actions(upd, "Güncellemeleri kontrol et" to { Updater.checkAndInstall(this) })

        // Günlük (sorun giderme)
        val logCard = card(root, "🛠  Sorun giderme", null)
        val logBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        lateinit var toggle: TextView
        toggle = ghostButton(logCard, "Günlüğü göster") {
            val show = logBox.visibility != View.VISIBLE
            logBox.visibility = if (show) View.VISIBLE else View.GONE
            toggle.text = if (show) "Günlüğü gizle" else "Günlüğü göster"
            if (show) logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
        logCard.addView(logBox)
        logView = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(MUTED)
            setTextIsSelectable(true)
        }
        logScroll = ScrollView(this).apply {
            addView(logView)
            background = round(BG, dp(10).toFloat())
            setPadding(dp(10), dp(10), dp(10), dp(10))
            // Sayfanın kendisi de kaydırıldığı için, günlüğe dokununca kaydırmayı günlüğe bırak
            setOnTouchListener { v, _ ->
                v.parent.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
        logBox.addView(logScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320)).apply { topMargin = dp(8) })
        ghostButton(logBox, "Günlüğü temizle") {
            AppLog.clear()
            logView.text = ""
        }

        frame.addView(ScrollView(this).apply { addView(root); isVerticalScrollBarEnabled = false })

        // Alt şerit: son olay birkaç saniye görünür
        toast = TextView(this).apply {
            textSize = 14f
            setTextColor(TEXT)
            background = round(0xFF2B2A28.toInt(), dp(14).toFloat(), 0xFF3A3936.toInt())
            setPadding(dp(16), dp(12), dp(16), dp(12))
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
            elevation = dp(6).toFloat()
            setOnClickListener { main.removeCallbacks(hideToast); hideToast.run() }
        }
        frame.addView(toast, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(14), 0, dp(14), dp(20))
        })
        return frame
    }

    // ---------- Durum ----------

    private fun refreshStatus() {
        greetView.text = greeting()

        val watchOn = WatchLink.isConnected
        chipWatch.text = if (watchOn) "●  Saat bağlı" else "●  Saat bağlı değil"
        chipWatch.setTextColor(if (watchOn) OK else WARN)

        val account = CallControl.isAccountEnabled(this)
        val redirect = hasRedirectRole()
        val callReady = account != false && redirect
        chipCall.text = if (callReady) "●  Arama hazır" else "●  Arama kurulumu eksik"
        chipCall.setTextColor(if (callReady) OK else WARN)

        // Kurulum adımları: hepsi her zaman görünür (tamamlananlar ✓, yine de açılabilir)
        setupRows.removeAllViews()
        val steps = listOf<Triple<String, Boolean, () -> Unit>>(
            Triple("Anahtarlar", Keys.claude.isNotBlank() && Keys.github.isNotBlank(), { startActivity(Intent(this, KeysPage::class.java)) }),
            Triple("Arama hesabı", account != false, {
                CallControl.registerAccount(this)
                CallControl.openAccountSettings(this)
            }),
            Triple("Saatten arama", redirect, { requestRedirectRole() }),
            Triple("Pil kısıtlaması yok", isIgnoringBatteryLimits(), { requestNoBatteryLimits() }),
            Triple("Arka planda açılma", Settings.canDrawOverlays(this), { openOverlaySettings() }),
            Triple("Saat bağlı", watchOn, { WatchLink.connect(this) })
        )
        steps.forEach { (label, done, action) -> setupRow(label, done, action) }
        val missingCount = steps.count { !it.second }
        setupCard.background = round(CARD, dp(18).toFloat(), if (missingCount > 0) ACCENT else null)
        (setupCard.getChildAt(0) as TextView).text =
            if (missingCount > 0) "Kurulum · $missingCount adım eksik" else "Kurulum · hepsi tamam ✓"

        val today = Usage.total { Usage.isToday(it) }
        val month = Usage.total { Usage.isThisMonth(it) }
        costToday.text = Usage.cents(today.cost())
        costMonth.text = Usage.cents(month.cost())
        val budget = Usage.dailyBudget()
        costLast.text = (Usage.lastEntry()?.let { e ->
            val d = Usage.Delta.from(e)
            val mins = ((e.optLong("end") - e.optLong("t")) / 60_000).coerceAtLeast(0)
            "Son: ${e.optString("label").ifBlank { "görüşme" }.take(40)} · $mins dk · ${Usage.cents(d.cost())} · ${ago(e.optLong("t"))}"
        } ?: "Henüz kayıt yok.") +
            "\nGünlük uyarı sınırı: " + (if (budget <= 0) "kapalı" else Usage.cents(budget)) +
            " · bugün ${today.webSearches}/${Config.WEB_SEARCH_MAX_PER_DAY} internet araması"

        panelInfo.text = if (com.emir.watchbttest.widgets.Panel.isPinned(applicationContext))
            "● Ana ekranda ekli" else "○ Henüz ana ekrana eklenmedi"
        panelInfo.setTextColor(if (com.emir.watchbttest.widgets.Panel.isPinned(applicationContext)) OK else WARN)

        val briefOn = Briefing.isEnabled(this)
        briefInfo.text = if (briefOn) "Açık · her gün 08:30" else "Kapalı"
        briefToggle.text = if (briefOn) "Kapat" else "Aç"

        watchInfo.text = if (watchOn) "Bağlı. Saatte yazma, hızlı cevaplar ve fotoğraf galerisi kullanılabilir."
        else "Saat bağlı değil. Saatte ClaudeWatch uygulamasını aç; telefon kendiliğinden bağlanmayı dener."

        val facts = Memory.factEntries().size
        val notes = Memory.noteList().size
        val pending = Dream.pendingCount()
        memoryInfo.text = "$facts kalıcı bilgi · $notes görüşme notu · $pending döküm gece turunu bekliyor"
        dreamInfo.text = when {
            dreaming -> "Rüya görülüyor… (yarım dakika kadar sürebilir)"
            else -> Dream.lastRun()?.let { (t, msg) -> "Son rüya ${ago(t)}: $msg" } ?: "Henüz rüya görülmedi."
        }
        dreamButton.isEnabled = !dreaming
        dreamButton.alpha = if (dreaming) 0.5f else 1f
        dreamButton.text = if (dreaming) "Rüya görülüyor…" else "Şimdi rüya gör"

        val ideas = IdeaInbox.ideas()
        val last = ideas.lastOrNull()
        val checked = IdeaInbox.lastCheck.takeIf { it > 0 }?.let { ago(it) } ?: "henüz yok"
        ideaInfo.text = "Repo: ${Config.SCOUT_REPO}" +
            (if (Keys.github.isBlank()) "  (GitHub anahtarı eksik)" else "") +
            "\nSon kontrol: $checked · bugün ${IdeaInbox.callsToday()}/${Config.IDEA_MAX_CALLS_PER_DAY} arama · ${ideas.size} fikir" +
            (last?.let { "\nSon: ${it.optString("repo").substringAfter('/')} – ${it.optString("title")}" } ?: "")

        val convs = Conversations.list()
        val previewKey = ideas.takeLast(3).joinToString { it.optString("id") + it.optString("status") } + "|" +
            convs.take(2).joinToString { it.optLong("t").toString() } + "|" + (System.currentTimeMillis() / 60_000)
        if (previewKey != lastPreviewKey) {
        lastPreviewKey = previewKey
        ideaList.removeAllViews()
        ideas.reversed().take(3).forEach { i ->
            previewRow(ideaList, "${IdeasActivity.score(i)} · ${i.optString("repo").substringAfter('/')} · ${IdeasActivity.statusLabel(i)}",
                i.optString("title")) { startActivity(IdeaDetailActivity.intent(this, i.optString("id"))) }
        }

        convList.removeAllViews()
        convs.take(2).forEach { c ->
            val msgs = c.optJSONArray("msgs")
            val first = msgs?.let { m -> (0 until m.length()).map { m.getJSONObject(it) }.firstOrNull { it.optBoolean("u") }?.optString("text") }
            previewRow(convList, (if (c.optString("src") == "yazılı") "💬 " else "📞 ") + ago(c.optLong("t")),
                first?.take(70) ?: "Claude'un araması") { startActivity(ConversationActivity.intent(this, c.optLong("t"))) }
        }
        if (convs.isEmpty()) previewRow(convList, "", "Henüz kayıt yok; ilk görüşmeden sonra burada.", null)
        }

        val allowed = NotificationStore.allowedPackages()
        notifInfo.text = if (allowed.isEmpty()) "Okunacak uygulama seçilmedi."
        else "Okunan: " + allowed.joinToString { NotificationStore.KNOWN_APPS[it] ?: it }
    }

    private fun greeting(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val g = when (h) {
            in 5..11 -> "Günaydın"
            in 12..17 -> "Merhaba"
            in 18..22 -> "İyi akşamlar"
            else -> "İyi geceler"
        }
        return "$g Emir · ${SimpleDateFormat("d MMMM EEEE", trTR).format(Date())}"
    }

    private fun ago(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60_000
        return when {
            m < 1 -> "az önce"
            m < 60 -> "$m dk önce"
            m < 24 * 60 -> "${m / 60} sa önce"
            else -> SimpleDateFormat("d MMM HH:mm", trTR).format(Date(t))
        }
    }

    // ---------- Rüya ----------

    private fun dreamNow() {
        if (dreaming) return
        dreaming = true
        refreshStatus()
        val app = applicationContext
        thread(name = "dream-manual") {
            val (title, msg) = try {
                val r = Dream.run(app, VoiceSession.client(app), force = true)
                (if (r.changed) "Rüya tamam" else "Rüya bitti") to r.message
            } catch (e: Exception) {
                "Rüya görülemedi" to "Claude'a ulaşılamadı ya da cevap okunamadı.\n\n${e.message ?: e.javaClass.simpleName}"
            }
            AppLog.log("Rüya: $msg")
            main.post {
                dreaming = false
                refreshStatus()
                if (!isFinishing && !isDestroyed) {
                    AlertDialog.Builder(this).setTitle(title).setMessage(msg)
                        .setPositiveButton("Tamam", null)
                        .setNeutralButton("Notları aç") { _, _ -> startActivity(Intent(this, MemoryActivity::class.java)) }
                        .show()
                }
            }
        }
    }

    private fun briefNow() {
        val app = applicationContext
        thread(name = "briefing-manual") {
            val text = try { Briefing.deliver(app) } catch (e: Exception) { "Brifing hazırlanamadı: ${e.message}" }
            main.post {
                if (!isFinishing && !isDestroyed) {
                    AlertDialog.Builder(this).setTitle("Sabah brifingi").setMessage(text + "\n\n(Saate de gönderildi.)")
                        .setPositiveButton("Tamam", null).show()
                }
            }
        }
    }

    private fun chooseBudget() {
        val values = doubleArrayOf(0.0, 0.25, 0.5, 1.0, 2.0, 5.0)
        val labels = values.map { if (it == 0.0) "Kapalı" else "$" + String.format(Locale.US, "%.2f", it) }.toTypedArray()
        val cur = values.indexOfFirst { kotlin.math.abs(it - Usage.dailyBudget()) < 0.001 }
        AlertDialog.Builder(this)
            .setTitle("Günlük harcama uyarısı")
            .setSingleChoiceItems(labels, cur) { d, i ->
                Usage.setDailyBudget(values[i])
                toastNow(if (values[i] == 0.0) "Günlük uyarı kapatıldı." else "Bugünkü harcama ${labels[i]}'ı geçince bildirim gelecek.")
                refreshStatus()
                d.dismiss()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun statBox(row: LinearLayout, label: String): TextView {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(BTN, dp(12).toFloat())
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        box.addView(TextView(this).apply { text = label; textSize = 12f; setTextColor(MUTED) })
        val value = TextView(this).apply {
            textSize = 22f
            setTextColor(TEXT)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        }
        box.addView(value)
        row.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            if (row.childCount == 0) marginEnd = dp(8)
        })
        return value
    }

    private fun confirmUndo() {
        AlertDialog.Builder(this)
            .setTitle("Son rüyayı geri al?")
            .setMessage("Son gece turunun eklediği, değiştirdiği ve sildiği bilgiler eski haline döner.")
            .setPositiveButton("Geri al") { _, _ ->
                val n = Dream.undoLast()
                toastNow(if (n == 0) "Geri alınacak rüya değişikliği yok." else "$n değişiklik geri alındı.")
                refreshStatus()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    // ---------- Bileşenler ----------

    /** Kart; [open] verilirse karta dokununca ayrıntı sayfası açılır (başlıkta "›"). */
    private fun card(parent: LinearLayout, title: String, subtitle: String?, open: (() -> Unit)? = null): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = if (open != null) pressable(CARD, dp(18).toFloat()) else round(CARD, dp(18).toFloat())
            setPadding(dp(16), dp(14), dp(16), dp(14))
            if (open != null) { isClickable = true; setOnClickListener { open() } }
        }
        c.addView(TextView(this).apply {
            text = if (open != null) android.text.SpannableString("$title   ›").apply {
                setSpan(android.text.style.ForegroundColorSpan(ACCENT), length - 1, length, 0)
            } else title
            textSize = 16f
            setTextColor(TEXT)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        })
        if (subtitle != null) c.addView(TextView(this).apply {
            text = subtitle
            textSize = 13f
            setTextColor(MUTED)
            setPadding(0, dp(4), 0, 0)
            setLineSpacing(0f, 1.15f)
        })
        parent.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        return c
    }

    private fun info(parent: LinearLayout): TextView = TextView(this).apply {
        textSize = 13f
        setTextColor(SOFT)
        setPadding(0, dp(8), 0, 0)
        setLineSpacing(0f, 1.15f)
        parent.addView(this)
    }

    private fun chip(): TextView = TextView(this).apply {
        textSize = 13f
        background = round(CARD, dp(14).toFloat())
        setPadding(dp(12), dp(9), dp(12), dp(9))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun tile(row: LinearLayout, icon: String, title: String, sub: String, primary: Boolean, onClick: () -> Unit) {
        val t = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pressable(if (primary) ACCENT else CARD, dp(18).toFloat())
            setPadding(dp(16), dp(16), dp(16), dp(16))
            isClickable = true
            setOnClickListener { onClick(); refreshStatus() }
        }
        t.addView(TextView(this).apply { text = icon; textSize = 24f })
        t.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(if (primary) Color.WHITE else TEXT)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(0, dp(10), 0, 0)
        })
        t.addView(TextView(this).apply {
            text = sub
            textSize = 12f
            setTextColor(if (primary) 0xFFFFE6DA.toInt() else MUTED)
        })
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        if (row.childCount == 0) lp.marginEnd = dp(10)
        row.addView(t, lp)
    }

    private fun actions(parent: LinearLayout, vararg items: Pair<String, () -> Unit>) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        items.forEachIndexed { i, (label, action) ->
            val b = buttonView(label, BTN, TEXT, action)
            row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i < items.size - 1) marginEnd = dp(8)
            })
        }
        parent.addView(row)
    }

    private fun primaryButton(parent: LinearLayout, label: String, action: () -> Unit): TextView =
        buttonView(label, ACCENT, Color.WHITE, action).also {
            parent.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        }

    private fun ghostButton(parent: LinearLayout, label: String, action: () -> Unit): TextView =
        buttonView(label, BTN, TEXT, action).also {
            parent.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        }

    private fun buttonView(label: String, bg: Int, fg: Int, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 14f
        setTextColor(fg)
        gravity = Gravity.CENTER
        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        background = pressable(bg, dp(12).toFloat())
        setPadding(dp(10), dp(12), dp(10), dp(12))
        isClickable = true
        setOnClickListener {
            action()
            refreshStatus()
        }
    }

    private fun setupRow(label: String, done: Boolean, action: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        row.addView(TextView(this).apply {
            text = (if (done) "✓  " else "○  ") + label
            textSize = 14f
            setTextColor(if (done) MUTED else TEXT)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val b = if (done) buttonView("Aç", BTN, MUTED, action) else buttonView("Düzelt", ACCENT, Color.WHITE, action)
        row.addView(b.apply { setPadding(dp(16), dp(8), dp(16), dp(8)) })
        setupRows.addView(row)
    }

    /** Kart içindeki küçük satır (son fikirler, son görüşmeler); dokununca ayrıntı. */
    private fun previewRow(parent: LinearLayout, meta: String, text: String, onClick: (() -> Unit)?) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = if (onClick != null) pressable(BTN, dp(12).toFloat()) else round(BTN, dp(12).toFloat())
            setPadding(dp(12), dp(9), dp(12), dp(9))
            if (onClick != null) { isClickable = true; setOnClickListener { onClick() } }
        }
        if (meta.isNotBlank()) row.addView(TextView(this).apply { this.text = meta; textSize = 11f; setTextColor(MUTED) })
        row.addView(TextView(this).apply {
            this.text = text; textSize = 14f; setTextColor(TEXT); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        parent.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    private fun round(color: Int, radius: Float, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun pressable(color: Int, radius: Float) =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(color, radius), round(Color.WHITE, radius))

    private fun showToast(text: String) {
        if (text.isBlank()) return
        toast.text = text
        if (toast.visibility != View.VISIBLE) {
            toast.alpha = 0f
            toast.visibility = View.VISIBLE
        }
        toast.animate().alpha(1f).setDuration(150).start()
        main.removeCallbacks(hideToast)
        main.postDelayed(hideToast, 6_000)
    }

    private fun toastNow(text: String) = showToast(text)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---------- İzinler ----------

    private fun requestRuntimePermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) perms += Manifest.permission.BLUETOOTH_CONNECT
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        perms += Manifest.permission.READ_PHONE_STATE // yanlışlıkla Claude hesabıyla başlayan normal aramayı SIM'e aktarmak için
        perms += Manifest.permission.READ_CALENDAR
        perms += Manifest.permission.WRITE_CALENDAR
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQ_PERMS)
    }

    private fun hasRedirectRole(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val rm = getSystemService(RoleManager::class.java)
        return rm.isRoleAvailable(RoleManager.ROLE_CALL_REDIRECTION) && rm.isRoleHeld(RoleManager.ROLE_CALL_REDIRECTION)
    }

    private fun requestRedirectRole() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            AppLog.log("Bu özellik Android 10+ gerektiriyor.")
            return
        }
        val rm = getSystemService(RoleManager::class.java)
        if (!rm.isRoleAvailable(RoleManager.ROLE_CALL_REDIRECTION)) {
            AppLog.log("Bu telefonda arama yönlendirme özelliği yok.")
            return
        }
        if (rm.isRoleHeld(RoleManager.ROLE_CALL_REDIRECTION)) {
            AppLog.log("Saatten arama zaten açık. Rehberde 'Claude' = ${Config.CLAUDE_NUMBER} olmalı.")
            return
        }
        @Suppress("DEPRECATION")
        startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_REDIRECTION), REQ_REDIRECT)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_REDIRECT) {
            AppLog.log(
                if (resultCode == RESULT_OK) "Saatten arama açıldı. Rehbere 'Claude' = ${Config.CLAUDE_NUMBER} ekle."
                else "Saatten arama izni verilmedi."
            )
            refreshStatus()
        }
    }

    private fun chooseNotificationApps() {
        val pkgs = NotificationStore.KNOWN_APPS.keys.toList()
        val checked = pkgs.map { it in NotificationStore.allowedPackages() }.toBooleanArray()
        AlertDialog.Builder(this)
            .setTitle("Okunacak uygulamalar")
            .setMultiChoiceItems(pkgs.map { NotificationStore.KNOWN_APPS[it] }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Kaydet") { _, _ ->
                val sel = pkgs.filterIndexed { i, _ -> checked[i] }.toSet()
                NotificationStore.setAllowed(sel)
                AppLog.log("Bildirim izin listesi: " + sel.joinToString { NotificationStore.KNOWN_APPS[it] ?: it }.ifEmpty { "boş" })
                refreshStatus()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun openNotificationAccess() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        AppLog.log("Listede Claude Watch'ı aç. Kayıtlar yalnızca telefonda, son 48 saat; doğrulama kodları saklanmaz.")
    }

    private fun isIgnoringBatteryLimits(): Boolean =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    @SuppressLint("BatteryLife")
    private fun requestNoBatteryLimits() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        AppLog.log("Xiaomi'de ayrıca: Uygulama bilgisi → Pil tasarrufu → 'Kısıtlama yok' seç.")
    }

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            AppLog.log("Ayar ekranı açılamadı: ${e.message}")
        }
        AppLog.log("Xiaomi'de ayrıca: Uygulama bilgisi → Diğer izinler → 'Arka planda açılır pencereler' ve 'Kilit ekranında göster'.")
    }

    companion object {
        private const val REQ_PERMS = 1
        private const val REQ_REDIRECT = 42
        const val EXTRA_UPDATE = "update"

        private const val BG = 0xFF141413.toInt()
        private const val CARD = 0xFF1F1E1D.toInt()
        private const val BTN = 0xFF2B2A28.toInt()
        private const val ACCENT = 0xFFD97757.toInt()
        private const val TEXT = 0xFFF5F4EF.toInt()
        private const val SOFT = 0xFFCFCCC4.toInt()
        private const val MUTED = 0xFF9C9890.toInt()
        private const val OK = 0xFF7FC48A.toInt()
        private const val WARN = 0xFFE8A15A.toInt()
    }
}
