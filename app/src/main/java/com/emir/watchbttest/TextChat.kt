package com.emir.watchbttest

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Sessiz mod: konuşamadığında uygulama içinden yazışma. Sesli görüşmeyle aynı ClaudeClient'ı
 * (aynı araçlar, aynı hafıza) kullanır; sadece giriş yazıdan gelir, cevap yazı olarak döner.
 * "Beni ara" yazılırsa konuşma sesli görüşmeye devredilir.
 *
 * Bütün durum ana iş parçacığında değişir; Claude isteği arka planda çalışır.
 */
object TextChat {

    class Line(val fromUser: Boolean, val text: String, val sources: List<Pair<String, String>> = emptyList())

    val lines = ArrayList<Line>()

    /** Ekran açıkken satır listesi değişince çağrılır. */
    var onChange: (() -> Unit)? = null

    var busy = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private val history = ArrayList<JSONObject>()
    private var pendingConfirm: CompletableFuture<Boolean>? = null

    /** Bir araç "evet / hayır" cevabı bekliyor; bu sırada Claude meşgul olsa da mesaj gönderilebilmeli. */
    val waitingConfirm get() = pendingConfirm != null
    private var turn = 0
    private var appRef: Context? = null
    private val idleEnd = Runnable { endSession() }

    private const val IDLE_MS = 10 * 60_000L

    private const val CHANNEL_NOTE =
        "YAZILI KANAL: Emir şu an sesle konuşamıyor, uygulamadan yazıyor. Cevabın ekranda okunacak: kısa ve düz metin yaz, " +
            "markdown ve emoji kullanma. Araçları ve hafızayı sesli görüşmedeki gibi kullan. " +
            "Emir 'beni ara' derse sen bir şey yapma, uygulama aramayı kendisi başlatır."

    fun send(context: Context, raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val app = context.applicationContext
        appRef = app

        // Bir araç onay bekliyorsa bu mesaj onay cevabıdır
        pendingConfirm?.let {
            add(true, text)
            pendingConfirm = null
            it.complete(VoiceSession.isYes(text))
            return
        }
        if (busy) return
        add(true, text)
        WatchLink.record('U', text)

        if (VoiceSession.active) {
            add(false, "Şu an sesli görüşme sürüyor, konuşarak devam edebilirsin.")
            return
        }
        if (wantsCall(text)) {
            handOverToCall(app)
            return
        }
        if (pendingFiles.isNotEmpty()) {
            // Eklenen dosya bu mesajla birlikte Claude'a gider (refleks ve "beni ara" atlanır)
            val blocks = pendingFiles.joinToString("\n\n") { com.emir.watchbttest.files.FileReader.promptBlock(it) }
            pendingFiles.clear()
            ask(app, blocks + "\n\n" + text)
            return
        }
        val reflex = Reflex.match(text)
        if (reflex != null) reflex(app, text, reflex) else ask(app, text)
    }

    private val pendingFiles = ArrayList<com.emir.watchbttest.files.AttachedFile>()

    /** Sohbete dosya ekler: bir sonraki mesajla Claude'a gider. Ana iş parçacığında çağır. */
    fun attach(context: Context, file: com.emir.watchbttest.files.AttachedFile) {
        appRef = context.applicationContext
        pendingFiles.add(file)
        add(false, "📎 ${file.name} eklendi (${file.originalChars} karakter" + (if (file.truncated) ", uzun olduğu için ilk kısmı" else "") +
            "). Ne yapmamı istediğini yaz.")
    }

    val pendingFileNames: List<String> get() = pendingFiles.map { it.name }

    /** Saatteki Evet / Hayır butonu. Bekleyen bir onay sorusu yoksa false döner. */
    fun answerFromWatch(context: Context, yes: Boolean): Boolean {
        if (pendingConfirm == null) return false
        send(context, if (yes) "evet" else "hayır")
        return true
    }

    /** Yeni sohbet: açık oturumu hafızaya özetleyip temizler. */
    fun endSession() {
        main.removeCallbacks(idleEnd)
        if (busy) return
        val app = appRef
        if (app != null && history.size >= 2) Memory.summarizeAsync(ArrayList(history), VoiceSession.client(app), "yazılı")
        history.clear()
        lines.clear()
        pendingFiles.clear()
        onChange?.invoke()
    }

    // ---------- iç işler ----------

    private fun add(fromUser: Boolean, text: String, sources: List<Pair<String, String>> = emptyList()) {
        lines.add(Line(fromUser, text, sources))
        onChange?.invoke()
        main.removeCallbacks(idleEnd)
        main.postDelayed(idleEnd, IDLE_MS)
    }

    private fun wantsCall(text: String): Boolean {
        val t = text.lowercase(Locale("tr", "TR"))
        return t.contains("beni ara") && !t.contains("beni arama")
    }

    private fun handOverToCall(app: Context) {
        VoiceSession.handoff = System.currentTimeMillis() to ArrayList(history)
        if (CallControl.startClaudeCall(app)) {
            add(false, "Arıyorum, aramayı açınca kaldığımız yerden sesle devam ederiz.")
            // Konuşma görüşmeye taşındı; görüşme bitince kendi özeti hafızaya yazılır
            history.clear()
        } else {
            VoiceSession.handoff = null
            add(false, "Arama başlatılamadı. Arama hesabı açık mı? (Ana ekrandaki kurulum adımları)")
        }
    }

    private fun trimHistory() {
        val max = Config.HISTORY_TURNS * 2
        while (history.size > max) history.removeAt(0)
        while (history.isNotEmpty() && history[0].optString("role") != "user") history.removeAt(0)
    }

    /** Refleks: net tek adımlık komut Claude'a gitmeden çalışır; tutmazsa Claude'a düşer. */
    private fun reflex(app: Context, text: String, m: Reflex.Match) {
        busy = true
        onChange?.invoke()
        thread(name = "reflex-text") {
            val reply = try {
                Reflex.run(app, m, com.emir.watchbttest.usage.FeatureLog.TEXT)
            } catch (e: Exception) {
                null
            }
            main.post {
                busy = false
                if (reply == null) {
                    ask(app, text)
                    return@post
                }
                // Claude bir sonraki mesajda görsün (bağlam kopmasın)
                history.add(JSONObject().put("role", "user").put("content", text))
                history.add(JSONObject().put("role", "assistant").put("content", reply.speech + Reflex.actionNote(m, reply)))
                trimHistory()
                add(false, reply.speech)
                WatchLink.record('C', reply.speech)
                if (onChange == null) Notifier.showReply(app, reply.speech)
                else onChange?.invoke()
            }
        }
    }

    private fun ask(app: Context, text: String) {
        history.add(JSONObject().put("role", "user").put("content", text))
        trimHistory()
        busy = true
        onChange?.invoke()
        val myTurn = ++turn
        val msgs = JSONArray(history)
        val answer = StringBuilder()
        val sources = ArrayList<Pair<String, String>>()

        val listener = object : ClaudeClient.Listener {
            override fun onSentence(text: String) { answer.append(text).append(' ') }
            override fun onSources(found: List<Pair<String, String>>) { sources.addAll(found) }
            override fun onToolStart(name: String) {}
            override fun onRetryWait(seconds: Int) {}

            override fun confirm(question: String): Boolean {
                val f = CompletableFuture<Boolean>()
                main.post {
                    pendingConfirm = f
                    add(false, "$question (evet / hayır)")
                    WatchLink.ask(question)
                    if (onChange == null) Notifier.showReply(app, "$question (uygulamadan evet / hayır yaz)")
                }
                return try {
                    f.get(10, TimeUnit.MINUTES)
                } catch (e: Exception) {
                    main.post { if (pendingConfirm === f) pendingConfirm = null }
                    false
                }
            }
        }

        thread(name = "claude-text-$myTurn") {
            var actions: List<String> = emptyList()
            val error = try {
                // Her yazılı mesaj kullanım ekranında ayrı satır (eskiden son sesli görüşmenin üstüne yazılıyordu)
                actions = Usage.separate("💬 " + text.take(40)) {
                    VoiceSession.client(app).ask(msgs, listener, CHANNEL_NOTE, channel = com.emir.watchbttest.usage.FeatureLog.TEXT)
                }
                null
            } catch (e: Exception) {
                e
            }
            main.post { finish(error, answer.toString(), actions, sources) }
        }
    }

    private fun finish(error: Exception?, raw: String, actions: List<String>, sources: List<Pair<String, String>>) {
        busy = false
        WatchLink.status("Hazır")
        WatchLink.cost()
        if (error != null) AppLog.log("Claude hatası (yazılı): ${error.message}")
        val reply = raw.replace(Regex("\\[İşlem kaydı:[^\\]]*\\]?"), "").trim()
        if (reply.isEmpty()) {
            if (history.lastOrNull()?.optString("role") == "user") history.removeAt(history.lastIndex)
            add(false, if (error != null) "Claude'a ulaşamadım: ${error.message}" else "Cevap gelmedi, tekrar dener misin?")
        } else {
            val note = if (actions.isEmpty()) "" else "\n[İşlem kaydı: ${actions.joinToString(" | ")}]"
            history.add(JSONObject().put("role", "assistant").put("content", reply + note))
            add(false, reply, sources.distinctBy { it.second }.take(5))
            WatchLink.record('C', reply)
            // Sohbet ekranı açık değilse cevap bildirim olarak gider; Huawei Health saate iletir.
            if (onChange == null) appRef?.let { Notifier.showReply(it, reply) }
        }
    }
}
