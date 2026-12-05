package com.emir.watchbttest

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.huawei.wearengine.HiWear
import com.huawei.wearengine.auth.AuthCallback
import com.huawei.wearengine.auth.Permission
import com.huawei.wearengine.device.Device
import com.huawei.wearengine.p2p.Message
import com.huawei.wearengine.p2p.P2pClient
import com.huawei.wearengine.p2p.Receiver
import com.huawei.wearengine.p2p.SendCallback

/**
 * Telefon <-> saat (ClaudeWatch uygulaması) mesajlaşması, Huawei Wear Engine ile.
 *
 * Protokol (düz metin, "TÜR|metin"):
 *   telefon -> saat:  "U|..." kullanıcının söylediği, "C|..." Claude'un cevabı,
 *                     "S|..." durum yazısı, "H|" geçmiş başlıyor (ekranı temizle)
 *                     "Q|..." Claude onay soruyor (saatte Evet / Hayır çıkar)
 *   saat -> telefon:  "HELLO" (uygulama açıldı, geçmişi gönder), "TALK" (Claude'u ara),
 *                     "YES" / "NO" (onay sorusunun cevabı), "W|..." (saatten yazılan mesaj),
 *                     "GALLERY" (son fotoğraflar), "VIEW|id|zoom|cx|cy" (fotoğrafın bir bölgesi)
 *   telefon -> saat:  ... "K|..." (ana ekrandaki harcama satırı)
 *                     "M|Hızlı" / "M|Derin" görüşmenin modeli (görüşme bitince "M|" boş: etiketi gizle)
 */
object WatchLink {

    private const val MAX_HISTORY = 20   // saate gönderilecek en fazla mesaj
    private const val MAX_BYTES = 900    // tek mesajın üst sınırı (saatin belleği küçük)
    private const val SEND_OK = 207
    private const val KEEPALIVE_MS = 5 * 60 * 1000L   // bağlantı kontrolü sıklığı

    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var p2p: P2pClient? = null

    @Volatile
    private var device: Device? = null

    private val history = ArrayDeque<Pair<Char, String>>()

    val isConnected: Boolean get() = device != null

    private val receiver = object : Receiver {
        override fun onReceiveMessage(message: Message) {
            val text = String(message.data ?: ByteArray(0), Charsets.UTF_8).trim()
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
        HiWear.getAuthClient(app).requestPermission(object : AuthCallback {
            override fun onOk(granted: Array<out Permission>?) {
                AppLog.log("Wear Engine izni verildi: ${granted?.joinToString { it.name } ?: "-"}")
                findWatch()
            }

            override fun onCancel() {
                AppLog.log("Wear Engine izni iptal edildi.")
            }
        }, Permission.DEVICE_MANAGER)
            .addOnFailureListener { e -> AppLog.log("Wear Engine izin hatası: ${describe(e)}") }
    }

    /**
     * Arka plan servisinden: izin daha önce verildiyse sessizce bağlanır (izin ekranı açmaz) ve
     * bağlantıyı ayakta tutar. Uygulama güncellenince ya da Xiaomi uygulamayı kapatınca saat
     * "Telefona ulaşılamadı" demesin diye; eskiden yalnızca "5. Saati bağla" butonu bağlıyordu.
     */
    fun autoConnect(context: Context) {
        init(context)
        main.removeCallbacks(keepAlive)
        main.post(keepAlive)
    }

    private var notFoundLogged = false

    private val keepAlive = object : Runnable {
        override fun run() {
            checkLink()
            main.postDelayed(this, KEEPALIVE_MS)
        }
    }

    /** Bağlı değilse (ya da kayıtlı saat koptuysa) yeniden bağlanır. */
    private fun checkLink() {
        HiWear.getAuthClient(app).checkPermission(Permission.DEVICE_MANAGER)
            .addOnSuccessListener { granted ->
                if (granted != true) return@addOnSuccessListener
                val d = device
                if (d == null) {
                    findWatch()
                    return@addOnSuccessListener
                }
                HiWear.getDeviceClient(app).bondedDevices.addOnSuccessListener { list ->
                    val now = list?.firstOrNull { it.uuid == d.uuid }
                    if (now == null || !now.isConnected) {
                        AppLog.log("Saat bağlantısı koptu, yeniden bağlanılıyor.")
                        try { p2p?.unregisterReceiver(receiver) } catch (_: Exception) {}
                        device = null
                        findWatch()
                    }
                }
            }
            .addOnFailureListener { e -> AppLog.log("Wear Engine izin kontrolü: ${describe(e)}") }
    }

    /** Wear Engine hatasının kodunu da yazar (ör. 12 = Internal error; uygulama kimliği/izin sorunları). */
    private fun describe(e: Exception): String {
        val code = (e as? com.huawei.wearengine.WearEngineException)?.errorCode
        return if (code != null) "kod $code, ${e.message}" else "${e.javaClass.simpleName}: ${e.message}"
    }

    private fun findWatch() {
        HiWear.getDeviceClient(app).bondedDevices
            .addOnSuccessListener { list ->
                list?.forEach { AppLog.log("Cihaz: ${it.name} (${it.model}), bağlı: ${it.isConnected}") }
                val d = list?.firstOrNull { it.isConnected }
                if (d == null) {
                    if (!notFoundLogged) AppLog.log("Bağlı Huawei saati bulunamadı. Huawei Health açık ve saat bağlı mı?")
                    notFoundLogged = true
                    return@addOnSuccessListener
                }
                val client = HiWear.getP2pClient(app).apply {
                    setPeerPkgName(Config.WATCH_PKG)
                    setPeerFingerPrint(Config.WATCH_FINGERPRINT)
                }
                p2p = client

                client.isAppInstalled(d, Config.WATCH_PKG)
                    .addOnSuccessListener { ok -> AppLog.log("ClaudeWatch saatte kurulu mu: $ok") }
                    .addOnFailureListener { e -> AppLog.log("Kurulum kontrolü başarısız: ${e.message}") }

                client.registerReceiver(d, receiver)
                    .addOnSuccessListener {
                        device = d
                        notFoundLogged = false
                        AppLog.log("Saat bağlandı: ${d.name}")
                        status("Telefona bağlandı")
                    }
                    .addOnFailureListener { e -> AppLog.log("Saatten mesaj alıcısı kurulamadı: ${e.message}") }
            }
            .addOnFailureListener { e -> AppLog.log("Cihaz listesi alınamadı: ${e.message}") }
    }

    // ---------- Telefondan saate ----------

    /** Konuşma mesajını geçmişe ekler; saat bağlıysa gönderir. kind: 'U' kullanıcı, 'C' Claude. */
    fun record(kind: Char, text: String) {
        // Rüya ve brifing arka plan iş parçacığından çağırıyor: geçmiş listesi yalnızca ana iş parçacığında değişsin
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { record(kind, text) }
            return
        }
        history.addLast(kind to text)
        while (history.size > MAX_HISTORY) history.removeFirst()
        send(kind, text)
    }

    /** Saate giden son sohbet satırları (U = Emir, C = Claude), eskiden yeniye. */
    fun recent(): List<Pair<Char, String>> = history.toList()

    /** Saatin ana ekranındaki harcama satırı: "K|Bugün $0.42 · son $0.03" */
    fun cost() {
        val last = Usage.lastEntry()?.let { "  ·  son " + Usage.cents(Usage.Delta.from(it).cost()) } ?: ""
        send('K', Usage.todayLine() + last)
    }

    /** Saatte hangi modelle konuşulduğu: "M|Hızlı", "M|Derin" ya da boş (görüşme yok). */
    fun model(label: String) {
        modelLabel = label
        send('M', label)
    }

    @Volatile private var modelLabel = ""

    /** Jarvis panosu: "B|başlık\netiket\tdeğer\n..." (en çok 6 satır; saat kart olarak gösterir). */
    fun panel(st: com.emir.watchbttest.widgets.Panel.State) = send('B', panelText(st))

    internal fun panelText(st: com.emir.watchbttest.widgets.Panel.State): String =
        (listOf(st.title.replace('\n', ' ')) + st.lines.take(6).map {
            it.label.replace(Regex("[\\t\\n]"), " ") + "\t" + it.value.replace(Regex("[\\t\\n]"), " ")
        }).joinToString("\n")

    /** Saatteki durum satırını günceller. */
    fun status(text: String) = send('S', text)

    /** Az önce gönderilen fotoğraf: "P|dosya|id|zoom|cx|cy"; saat resmi bu adla açar. */
    fun photoName(info: String) = send('P', info)

    /** Son fotoğrafların listesi: "G|id~etiket;id~etiket..." */
    fun gallery(items: String) = send('G', items)

    /** Claude onay soruyor: saatte soru + Evet / Hayır butonları çıkar. */
    fun ask(question: String) = send('Q', question)

    /** Saate bir fotoğraf dosyası gönderir; saat uygulaması gelince tam ekran açar. */
    fun sendPhoto(file: java.io.File, done: (Boolean, String) -> Unit) {
        val d = device
        val c = p2p
        if (d == null || c == null) {
            done(false, "Saat bağlı değil")
            return
        }
        val msg = Message.Builder().setPayload(file).build()
        c.send(d, msg, object : SendCallback {
            override fun onSendResult(resultCode: Int) {
                main.post { done(resultCode == SEND_OK, "sonuç $resultCode") }
            }

            override fun onSendProgress(progress: Long) {}
        }).addOnFailureListener { e -> main.post { done(false, describe(e)) } }
    }

    private fun send(kind: Char, text: String) {
        val d = device ?: return
        val c = p2p ?: return
        val msg = Message.Builder().setPayload(truncateUtf8("$kind|$text", MAX_BYTES)).build()
        c.send(d, msg, object : SendCallback {
            override fun onSendResult(resultCode: Int) {
                if (resultCode != SEND_OK) AppLog.log("Saate gönderim sonucu: $resultCode. Saatte uygulama açık mı?")
            }

            override fun onSendProgress(progress: Long) {}
        }).addOnFailureListener { e -> AppLog.log("Saate gönderilemedi: ${e.message}") }
    }

    private fun truncateUtf8(s: String, maxBytes: Int): ByteArray {
        val b = s.toByteArray(Charsets.UTF_8)
        if (b.size <= maxBytes) return b
        var cut = maxBytes - 3
        // Çok baytlı bir karakterin (ş, ğ, ı...) ortasından kesme
        while (cut > 0 && (b[cut].toInt() and 0xC0) == 0x80) cut--
        return b.copyOf(cut) + "...".toByteArray(Charsets.UTF_8)
    }

    // ---------- Saatten telefona ----------

    private fun onMessageFromWatch(text: String) {
        if (text.startsWith("VIEW|")) {
            PhotoToWatch.view(app, text)
            return
        }
        if (text == "GALLERY") {
            PhotoToWatch.sendGallery(app)
            return
        }
        if (text.startsWith("W|")) {
            // Saatten yazılı mesaj (hazır cümle ya da saat klavyesi): yazılı sohbete gider
            val msg = text.substring(2).trim()
            AppLog.log("Saatten yazı: ${msg.length} karakter")
            if (msg.isNotEmpty()) {
                TextChat.send(app, msg)
                status(if (TextChat.busy) "Claude yazıyor..." else "Hazır")
            }
            return
        }
        AppLog.log("Saatten mesaj: $text")
        when (text) {
            "HELLO" -> sendHistory()
            "YES", "NO" -> {
                if (!TextChat.answerFromWatch(app, text == "YES")) status("Bekleyen soru yok")
            }
            "TALK" -> {
                if (CallControl.startClaudeCall(app)) status("Claude arıyor, aramayı aç")
                else status(if (VoiceSession.active) "Görüşme zaten sürüyor" else "Arama başlatılamadı")
            }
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
            status(if (VoiceSession.active) "Görüşme sürüyor" else "Hazır")
            send('M', if (VoiceSession.active) modelLabel else "")
            cost()
            try { panel(com.emir.watchbttest.widgets.Panel.state(app)) } catch (e: Exception) { AppLog.log("Pano saate gönderilemedi: ${e.message}") }
        }, 300L * (items.size + 1))
    }
}
