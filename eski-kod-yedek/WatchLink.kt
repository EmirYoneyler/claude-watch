package com.emir.watchbttest

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import com.huawei.wearengine.HiWear
import com.huawei.wearengine.auth.AuthCallback
import com.huawei.wearengine.auth.Permission
import com.huawei.wearengine.device.Device
import com.huawei.wearengine.p2p.Message
import com.huawei.wearengine.p2p.P2pClient
import com.huawei.wearengine.p2p.Receiver
import com.huawei.wearengine.p2p.SendCallback

/**
 * Telefon <-> saat (ClaudeWatch) mesajlaşması, Huawei Wear Engine P2P ile.
 *
 * Protokol (düz metin, "TÜR|metin"):
 *   telefon -> saat:  "U|..." senin söylediğin, "C|..." Claude'un cevabı,
 *                     "S|..." durum yazısı, "H|" geçmiş başlıyor (ekranı temizle)
 *   saat -> telefon:  "HELLO" (uygulama açıldı, geçmişi gönder), "TALK" (Claude'u ara)
 */
object WatchLink {

    /** Saat uygulamasının paket adı (DevEco config.json -> bundleName). */
    const val WATCH_PKG = "com.emir.claudewatch"

    /**
     * Saat uygulamasının parmak izi. Saat uygulamasını imzaladıktan sonra
     * dolduracağız (biçim: "<bundleName>_<açık anahtar>").
     */
    const val WATCH_FINGERPRINT = ""

    private const val MAX_HISTORY = 20       // saate gönderilecek en fazla mesaj
    private const val MAX_BYTES = 900        // tek mesajın üst sınırı (saatin belleği küçük)

    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var p2p: P2pClient? = null
    @Volatile private var device: Device? = null
    private val history = ArrayDeque<Pair<Char, String>>()

    val isConnected: Boolean get() = device != null

    private val receiver = object : Receiver {
        override fun onReceiveMessage(m: Message) {
            val text = String(m.data ?: ByteArray(0), Charsets.UTF_8).trim()
            main.post { onMessageFromWatch(text) }
        }
    }

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
    }

    /** İzin ister, bağlı saati bulur ve saatten gelen mesajları dinlemeye başlar. */
    fun connect(context: Context) {
        init(context)
        if (WATCH_FINGERPRINT.isBlank()) {
            Bus.log("Wear Engine: saat parmak izi henüz girilmedi (WatchLink.kt). Yine de deniyorum.")
        }
        HiWear.getAuthClient(app).requestPermission(object : AuthCallback {
            override fun onOk(granted: Array<out Permission>?) {
                Bus.log("Wear Engine izni: ${granted?.joinToString { it.name } ?: "-"}")
                findWatch()
            }

            override fun onCancel() {
                Bus.log("Wear Engine izni iptal edildi.")
            }
        }, Permission.DEVICE_MANAGER)
            .addOnFailureListener { e -> Bus.log("Wear Engine izin hatası: ${e.message}") }
    }

    private fun findWatch() {
        HiWear.getDeviceClient(app).bondedDevices
            .addOnSuccessListener { list ->
                list?.forEach { Bus.log("Cihaz: ${it.name} (${it.model}) bağlı=${it.isConnected}") }
                val d = list?.firstOrNull { it.isConnected }
                if (d == null) {
                    Bus.log("Bağlı Huawei saati bulunamadı. Huawei Health açık mı?")
                    return@addOnSuccessListener
                }
                val client = HiWear.getP2pClient(app).apply {
                    setPeerPkgName(WATCH_PKG)
                    setPeerFingerPrint(WATCH_FINGERPRINT)
                }
                p2p = client

                client.isAppInstalled(d, WATCH_PKG)
                    .addOnSuccessListener { ok -> Bus.log("ClaudeWatch saatte kurulu mu: $ok") }
                    .addOnFailureListener { e -> Bus.log("Kurulum kontrolü başarısız: ${e.message}") }

                client.registerReceiver(d, receiver)
                    .addOnSuccessListener {
                        device = d
                        Bus.log("Saat bağlandı ✔ ${d.name}")
                        send('S', "Telefona bağlandı")
                    }
                    .addOnFailureListener { e -> Bus.log("Saatten mesaj alıcısı kurulamadı: ${e.message}") }
            }
            .addOnFailureListener { e -> Bus.log("Cihaz listesi alınamadı: ${e.message}") }
    }

    // ---------- Telefondan saate ----------

    /** Konuşma mesajını geçmişe ekler ve saat bağlıysa gönderir. */
    fun record(kind: Char, text: String) {
        if (!::app.isInitialized) return
        if (kind == 'U' || kind == 'C') {
            history.addLast(kind to text)
            while (history.size > MAX_HISTORY) history.removeFirst()
        }
        send(kind, text)
    }

    private fun send(kind: Char, text: String) {
        val d = device ?: return
        val c = p2p ?: return
        val payload = truncateUtf8("$kind|$text", MAX_BYTES)
        val msg = Message.Builder().setPayload(payload).build()
        c.send(d, msg, object : SendCallback {
            override fun onSendResult(resultCode: Int) {
                // 207 = başarılı; diğer kodları log'a yaz
                if (resultCode != 207) Bus.log("Saate gönderim sonucu: $resultCode")
            }

            override fun onSendProgress(progress: Long) {}
        }).addOnFailureListener { e -> Bus.log("Saate gönderilemedi: ${e.message}") }
    }

    private fun truncateUtf8(s: String, maxBytes: Int): ByteArray {
        val b = s.toByteArray(Charsets.UTF_8)
        if (b.size <= maxBytes) return b
        var cut = maxBytes - 3
        // Çok baytlı bir karakterin (ş, ğ, ı...) ortasından kesme
        while (cut > 0 && (b[cut].toInt() and 0xC0) == 0x80) cut--
        return b.copyOf(cut) + "...".toByteArray()
    }

    // ---------- Saatten telefona ----------

    private fun onMessageFromWatch(text: String) {
        Bus.log("Saatten mesaj: $text")
        when (text) {
            "HELLO" -> sendHistory()
            "TALK" -> startClaudeCall()
        }
    }

    /** Saat uygulaması açılınca geçmişi sırayla gönderir (saati boğmamak için aralıklı). */
    private fun sendHistory() {
        send('H', "")
        val items = history.toList()
        items.forEachIndexed { i, (kind, text) ->
            main.postDelayed({ send(kind, text) }, 300L * (i + 1))
        }
        main.postDelayed({
            send('S', if (ClaudeVoice.active) "Görüşme sürüyor" else "Hazır")
        }, 300L * (items.size + 1))
    }

    /** Saatteki "Konuş" butonu: Claude'dan gelen sahte aramayı başlatır. */
    private fun startClaudeCall() {
        if (ClaudeVoice.active) { send('S', "Görüşme zaten sürüyor"); return }
        ClaudeVoice.armed = true
        try {
            val tm = app.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            val handle = PhoneAccountHandle(ComponentName(app, FakeCallService::class.java), "claude")
            tm.addNewIncomingCall(handle, Bundle())
            send('S', "Claude arıyor, aramayı aç")
        } catch (e: Exception) {
            Bus.log("Saatten arama başlatılamadı: ${e.message}")
            send('S', "Arama başlatılamadı")
        }
    }
}