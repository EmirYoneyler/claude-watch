package com.emir.watchbttest

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.emir.watchbttest.ideas.IdeaInbox
import com.emir.watchbttest.notifications.NotificationStore

/**
 * Ana ekran: kurulum adımları, ses ayarları ve günlük.
 * Asıl iş arka planda (AssistantService, VoiceSession, FakeCallService) yapılır.
 */
class MainActivity : AppCompatActivity() {

    /** Galeriden fotoğraf seç -> saate gönder */
    private val pickPhoto = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) PhotoToWatch.send(this, uri) }

    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var statusView: TextView
    private lateinit var ideaView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight)
        super.onCreate(savedInstanceState)

        Notifier.createChannels(this)
        VoiceSession.init(this)
        WatchLink.init(this)
        IdeaInbox.init(this)

        setContentView(buildUi())
        requestRuntimePermissions()
        AssistantService.start(this)
        DreamWorker.schedule(this)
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
        }
    }

    override fun onPause() {
        AppLog.listener = null
        super.onPause()
    }

    // ---------- Arayüz ----------

    private fun buildUi(): View {
        val pad = dp(16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        root.addView(TextView(this).apply {
            text = "Claude Watch"
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
        })
        statusView = TextView(this).apply { textSize = 14f; setPadding(0, dp(4), 0, dp(8)) }
        root.addView(statusView)

        section(root, "Kullan")
        button(root, "🤖 Claude'u ara") { CallControl.startClaudeCall(this) }
        button(root, "💬 Claude'a yaz (sessiz mod)") { startActivity(Intent(this, ChatActivity::class.java)) }

        section(root, "Kurulum (bir kez)")
        button(root, "1. Arama hesabını kaydet ve aç") {
            CallControl.registerAccount(this)
            CallControl.openAccountSettings(this)
        }
        button(root, "2. Saatten aramayı etkinleştir") { requestRedirectRole() }
        button(root, "3. Pil kısıtlamasını kaldır") { requestNoBatteryLimits() }
        button(root, "4. Arka planda uygulama açma izni") { openOverlaySettings() }
        button(root, "5. Saati bağla (ClaudeWatch uygulaması)") { WatchLink.connect(this) }
        button(root, "📷 Saate foto gönder") { pickPhoto.launch("image/*") }

        section(root, "Fikir Avcısı")
        ideaView = TextView(this).apply { textSize = 14f; setPadding(0, 0, 0, dp(4)) }
        root.addView(ideaView)
        button(root, "📋 Fikirler ve taramalar") { startActivity(Intent(this, IdeasActivity::class.java)) }
        button(root, "📊 Kullanım") { startActivity(Intent(this, UsageActivity::class.java)) }
        button(root, "🧠 Hafıza notları") { startActivity(Intent(this, MemoryActivity::class.java)) }
        button(root, "💡 Fikir kutusunu şimdi kontrol et") {
            IdeaInbox.checkNow(this)
            AppLog.log("Fikir kutusu kontrol ediliyor...")
        }
        button(root, "📞 Son fikri anlatsın (test araması)") {
            val last = IdeaInbox.ideas().lastOrNull()
            if (last == null) AppLog.log("Henüz fikir yok. Önce kutuyu kontrol et.")
            else IdeaInbox.callAbout(last, test = true)
        }

        section(root, "Gece hafıza turu (rüya)")
        button(root, "🌙 Şimdi rüya gör (elle dene)") {
            AppLog.log("Rüya başlıyor...")
            kotlin.concurrent.thread(name = "dream-manual") {
                try {
                    AppLog.log("Rüya: " + Dream.run(applicationContext, VoiceSession.client(applicationContext)).message)
                } catch (e: Exception) {
                    AppLog.log("Rüya başarısız: ${e.message}")
                }
            }
        }
        button(root, "↩️ Son rüya değişikliklerini geri al") { AppLog.log("Geri alınan işlem: ${Dream.undoLast()}") }

        section(root, "Bildirimler (ne kaçırdım?)")
        button(root, "🔔 Bildirim erişimini aç") { openNotificationAccess() }
        button(root, "📋 Hangi uygulamalar okunsun?") { chooseNotificationApps() }

        section(root, "Güncelleme")
        button(root, "⬆️ Güncellemeleri kontrol et (sürüm ${BuildConfig.VERSION_CODE})") { Updater.checkAndInstall(this) }
        button(root, "⌚ Saat uygulamasını indir (haps klasörüne)") { WatchAppDownloader.download(this) }

        section(root, "Ses")
        button(root, "🔇 Telefonun sesi gitti mi? Düzelt") { VoiceSession.fixStuckAudio(this) }
        button(root, "🔊 Sesi değiştir") { VoiceSession.nextVoice() }
        button(root, "⏩ Konuşma hızını değiştir") { VoiceSession.nextRate() }

        // Günlük normalde gizli; bir sorun olunca açıp bakmak için
        val logBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        lateinit var toggle: Button
        toggle = Button(this).apply {
            text = "Sorun giderme günlüğünü göster"
            isAllCaps = false
            setOnClickListener {
                val show = logBox.visibility != View.VISIBLE
                logBox.visibility = if (show) View.VISIBLE else View.GONE
                toggle.text = if (show) "Günlüğü gizle" else "Sorun giderme günlüğünü göster"
                if (show) logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
        root.addView(toggle)
        root.addView(logBox)
        button(logBox, "Günlüğü temizle") {
            AppLog.clear()
            logView.text = ""
        }
        logView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        logScroll = ScrollView(this).apply {
            addView(logView)
            // Sayfanın kendisi de kaydırıldığı için, günlüğe dokununca kaydırmayı günlüğe bırak
            setOnTouchListener { v, _ ->
                v.parent.requestDisallowInterceptTouchEvent(true)
                false
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(320))
        }
        logBox.addView(logScroll)

        return ScrollView(this).apply { addView(root) }
    }

    private fun section(parent: LinearLayout, title: String) {
        parent.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(16), 0, dp(4))
        })
    }

    private fun button(parent: LinearLayout, text: String, onClick: () -> Unit) {
        parent.addView(Button(this).apply {
            this.text = text
            isAllCaps = false
            setOnClickListener {
                onClick()
                refreshStatus()
            }
        })
    }

    private fun refreshStatus() {
        val account = when (CallControl.isAccountEnabled(this)) {
            true -> "açık"
            false -> "KAPALI (1. adım)"
            null -> "bilinmiyor"
        }
        val redirect = if (hasRedirectRole()) "açık" else "KAPALI (2. adım)"
        val battery = if (isIgnoringBatteryLimits()) "kısıtlama yok" else "KISITLI (3. adım)"
        val watch = if (WatchLink.isConnected) "bağlı" else "bağlı değil"
        statusView.text = "Arama hesabı: $account\nSaatten arama: $redirect\nPil: $battery\nSaat uygulaması: $watch"
        val ideas = IdeaInbox.ideas()
        val last = ideas.lastOrNull()
        val checked = IdeaInbox.lastCheck.takeIf { it > 0 }
            ?.let { java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(it)) } ?: "henüz yok"
        ideaView.text = "Repo: ${Config.SCOUT_REPO}" +
            (if (BuildConfig.GITHUB_TOKEN.isBlank()) " (GITHUB_TOKEN EKSİK)" else "") +
            "\nSon kontrol: $checked · bugünkü arama: ${IdeaInbox.callsToday()}/${Config.IDEA_MAX_CALLS_PER_DAY}" +
            "\nToplam fikir: ${ideas.size}" +
            (last?.let { "\nSon: ${it.optString("repo").substringAfter('/')} – ${it.optString("title")}" } ?: "")
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---------- İzinler ----------

    private fun requestRuntimePermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) perms += Manifest.permission.BLUETOOTH_CONNECT
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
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
        NotificationStore.init(this)
        val pkgs = NotificationStore.KNOWN_APPS.keys.toList()
        val checked = pkgs.map { it in NotificationStore.allowedPackages() }.toBooleanArray()
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Okunacak uygulamalar")
            .setMultiChoiceItems(pkgs.map { NotificationStore.KNOWN_APPS[it] }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Kaydet") { _, _ ->
                val sel = pkgs.filterIndexed { i, _ -> checked[i] }.toSet()
                NotificationStore.setAllowed(sel)
                AppLog.log("Bildirim izin listesi: " + sel.joinToString { NotificationStore.KNOWN_APPS[it] ?: it }.ifEmpty { "boş" })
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
    }
}
