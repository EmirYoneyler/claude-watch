package com.emir.watchbttest

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.media.*
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var am: AudioManager
    private lateinit var tm: TelecomManager
    private lateinit var handle: PhoneAccountHandle
    private lateinit var logView: TextView

    private val sampleRate = 16000
    private val recordSeconds = 4

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight)
        super.onCreate(savedInstanceState)
        am = getSystemService(AUDIO_SERVICE) as AudioManager
        tm = getSystemService(TELECOM_SERVICE) as TelecomManager
        handle = PhoneAccountHandle(ComponentName(this, FakeCallService::class.java), "claude")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        fun button(text: String, onClick: () -> Unit) =
            Button(this).apply { this.text = text; setOnClickListener { onClick() } }
                .also { root.addView(it) }

        button("🤖 CLAUDE'U ARA") { ClaudeVoice.armed = true; startFakeCall() }
        button("⌚ Saatten aramayı etkinleştir") { requestRedirectRole() }
        button("📲 Saati bağla (ClaudeWatch uygulaması)") { WatchLink.connect(this) }
        button("🪟 Arka planda uygulama açma izni") {
            try {
                startActivity(
                    Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) { log("Ayar ekranı açılamadı: ${e.message}") }
        }
        button("🔊 Sesi değiştir (sıradaki)") { ClaudeVoice.nextVoice() }
        button("⏩ Konuşma hızını değiştir") { ClaudeVoice.nextRate() }
        button("1) Cihazları listele") { listDevices() }
        button("2) Saate yönlendir") { routeToBluetooth() }
        button("3) Kaydet (4 sn) + çal") { recordAndPlay() }
        button("Yönlendirmeyi kapat") { stopRouting() }
        button("4) Arama hesabını kaydet") { registerAccount() }
        button("5) Sahte arama başlat (test)") { ClaudeVoice.armed = false; startFakeCall() }
        button("Sahte aramayı bitir") { endFakeCall() }
        button("6) Bip sesi çal (saatten duy)") { playBeep() }
        button("7) Mikrofon kaynaklarını dene") { trySources() }
        button("8) Modu IN_COMMUNICATION yap") { forceCommMode() }
        button("Logu temizle") { logView.text = "" }

        logView = TextView(this).apply { textSize = 13f }
        root.addView(ScrollView(this).apply { addView(logView) })
        setContentView(ScrollView(this).apply { addView(root) })

        Bus.sink = { log(it) }
        ClaudeVoice.init(this)
        WatchLink.init(this)
        requestPermissions()
    }

    private fun requestPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= 33) {
            perms += Manifest.permission.POST_NOTIFICATIONS
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 1)
        }
    }

    private fun log(msg: String) = runOnUiThread { logView.append("$msg\n") }

    private fun typeName(t: Int) = when (t) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BLUETOOTH_SCO"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BLUETOOTH_A2DP"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE_HEADSET"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "BUILTIN_EARPIECE"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "BUILTIN_SPEAKER"
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "BUILTIN_MIC"
        else -> "TYPE_$t"
    }

    // ---------- Saatten arama (yönlendirme rolü) ----------

    private fun requestRedirectRole() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            log("Bu özellik Android 10+ gerektiriyor."); return
        }
        val rm = getSystemService(android.app.role.RoleManager::class.java)
        val role = android.app.role.RoleManager.ROLE_CALL_REDIRECTION
        if (!rm.isRoleAvailable(role)) {
            log("Bu telefonda arama yönlendirme özelliği yok."); return
        }
        if (rm.isRoleHeld(role)) {
            log("Saatten arama zaten etkin. Rehberde 'Claude' = ${ClaudeRedirectService.CLAUDE_NUMBER}")
            return
        }
        @Suppress("DEPRECATION")
        startActivityForResult(rm.createRequestRoleIntent(role), 42)
    }

    @Deprecated("eski API ama çalışıyor")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 42) {
            log(
                if (resultCode == RESULT_OK)
                    "Yönlendirme izni verildi ✔ Rehbere 'Claude' = ${ClaudeRedirectService.CLAUDE_NUMBER} ekle."
                else "Yönlendirme izni verilmedi."
            )
        }
    }

    // ---------- Sahte arama ----------

    private fun registerAccount() {
        val account = PhoneAccount.builder(handle, "Claude")
            .setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER)
            .setSupportedUriSchemes(listOf(PhoneAccount.SCHEME_TEL))
            .build()
        tm.registerPhoneAccount(account)
        log("Arama hesabı kaydedildi. Açılan ekranda 'Claude' hesabını AÇ (etkinleştir).")
        try {
            startActivity(Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS))
        } catch (e: Exception) {
            log("Ayar ekranı açılamadı. Elle ara: Ayarlar'da 'Arama hesapları' / 'Calling accounts'.")
        }
    }

    private fun startFakeCall() {
        val enabled = try {
            tm.getPhoneAccount(handle)?.isEnabled
        } catch (e: Exception) {
            null
        }
        log("Hesap durumu: ${when (enabled) { true -> "AÇIK"; false -> "KAPALI (önce 4'e bas ve aç)"; null -> "bilinmiyor" }}")
        try {
            tm.addNewIncomingCall(handle, Bundle())
            log("Gelen arama istendi...")
        } catch (e: SecurityException) {
            log("Sistem reddetti: ${e.message}")
        } catch (e: Exception) {
            log("Hata: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun endFakeCall() {
        val c = FakeCallService.current
        if (c == null) log("Aktif sahte arama yok.") else c.onDisconnect()
    }

    // ---------- Ses testleri ----------

    /** Hoparlörü mikrofondan bağımsız test eder: 1 sn 800 Hz bip. */
    private fun playBeep() {
        thread {
            val n = sampleRate
            val pcm = ShortArray(n) { i ->
                (Math.sin(2 * Math.PI * 800 * i / sampleRate) * 12000).toInt().toShort()
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(n * 2)
                .build()
            track.write(pcm, 0, n)
            track.play()
            log("Bip çalınıyor (mod: ${am.mode}): ${track.routedDevice?.productName} (${track.routedDevice?.type?.let(::typeName)})")
            Thread.sleep(1300)
            track.release()
        }
    }

    /** Arama sürerken farklı kayıt kaynaklarını 2'şer sn dener, tepe seviyelerini yazar. */
    private fun trySources() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) { log("Mikrofon izni yok."); return }

        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION to "VOICE_COMMUNICATION",
            MediaRecorder.AudioSource.MIC to "MIC",
            MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
            MediaRecorder.AudioSource.DEFAULT to "DEFAULT"
        )
        thread {
            log("--- Kaynak testi (mod: ${am.mode}) — her biri 2 sn, saate konuşmaya devam et ---")
            for ((src, name) in sources) {
                try {
                    val minBuf = AudioRecord.getMinBufferSize(
                        sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                    )
                    val rec = AudioRecord(
                        src, sampleRate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, minBuf * 2
                    )
                    val buf = ShortArray(sampleRate * 2)
                    rec.startRecording()
                    var read = 0
                    while (read < buf.size) {
                        val k = rec.read(buf, read, minOf(minBuf, buf.size - read))
                        if (k <= 0) break
                        read += k
                    }
                    val dev = rec.routedDevice
                    rec.stop(); rec.release()
                    val peak = if (read > 0) (0 until read).maxOf { kotlin.math.abs(buf[it].toInt()) } else 0
                    log("$name -> tepe $peak | cihaz: ${dev?.productName} (${dev?.type?.let(::typeName)})")
                } catch (e: Exception) {
                    log("$name -> hata: ${e.message}")
                }
            }
            log("--- Kaynak testi bitti ---")
        }
    }

    /** Arama sürerken modu elle VoIP moduna çevirip saati iletişim cihazı yapar. */
    private fun forceCommMode() {
        log("Önceki mod: ${am.mode}")
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }?.let { log("Saate yönlendirme: ${am.setCommunicationDevice(it)}") }
        }
        log("Yeni mod: ${am.mode} (3 = IN_COMMUNICATION)")
    }

    // ---------- Önceki testler ----------

    private fun listDevices() {
        log("--- Cihazlar (mod: ${am.mode}) ---")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.availableCommunicationDevices.forEach {
                log("İletişim: ${it.productName} (${typeName(it.type)})")
            }
            log("Aktif iletişim cihazı: ${am.communicationDevice?.productName} (${am.communicationDevice?.type?.let(::typeName)})")
        }
        am.getDevices(AudioManager.GET_DEVICES_INPUTS).forEach {
            log("Giriş: ${it.productName} (${typeName(it.type)})")
        }
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach {
            log("Çıkış: ${it.productName} (${typeName(it.type)})")
        }
    }

    private fun routeToBluetooth() {
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val bt = am.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
            if (bt == null) {
                log("Bluetooth iletişim cihazı bulunamadı.")
                return
            }
            val ok = am.setCommunicationDevice(bt)
            log("setCommunicationDevice(${bt.productName}) -> $ok")
        } else {
            @Suppress("DEPRECATION")
            am.startBluetoothSco()
            @Suppress("DEPRECATION")
            am.isBluetoothScoOn = true
            log("startBluetoothSco çağrıldı (eski API).")
        }
    }

    private fun stopRouting() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            am.stopBluetoothSco()
            @Suppress("DEPRECATION")
            am.isBluetoothScoOn = false
        }
        am.mode = AudioManager.MODE_NORMAL
        log("Yönlendirme kapatıldı.")
    }

    private fun recordAndPlay() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            log("Mikrofon izni yok."); requestPermissions(); return
        }

        thread {
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val total = sampleRate * recordSeconds
            val pcm = ShortArray(total)

            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            log("Kayıt başladı (${recordSeconds} sn) — saate doğru konuş...")
            rec.startRecording()
            var read = 0
            while (read < total) {
                val n = rec.read(pcm, read, minOf(minBuf, total - read))
                if (n <= 0) break
                read += n
            }
            log("Gerçek kayıt cihazı: ${rec.routedDevice?.productName} (${rec.routedDevice?.type?.let(::typeName)})")
            rec.stop(); rec.release()

            val peak = if (read > 0) (0 until read).maxOf { kotlin.math.abs(pcm[it].toInt()) } else 0
            log("Kayıt bitti. Tepe seviye: $peak (çok düşükse ses gelmiyor)")
            if (read == 0) return@thread

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(read * 2)
                .build()
            track.write(pcm, 0, read)
            track.play()
            log("Çalınıyor: ${track.routedDevice?.productName} (${track.routedDevice?.type?.let(::typeName)})")
            Thread.sleep(recordSeconds * 1000L + 300)
            track.release()
            log("Test bitti.")
        }
    }

    override fun onDestroy() {
        Bus.sink = null
        stopRouting()
        super.onDestroy()
    }
}