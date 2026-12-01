package com.emir.watchbttest.ime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.Config
import com.emir.watchbttest.Memory
import com.emir.watchbttest.VoiceSession
import com.emir.watchbttest.tools.ActionJournal
import com.emir.watchbttest.tools.MemoryTool
import com.emir.watchbttest.usage.FeatureLog
import org.json.JSONObject
import java.util.Locale

/**
 * Jarvis klavyesi: tam klavye değil, tek satırlık sesli şerit. Mikrofona bas, Türkçe konuş (SpeechRecognizer, tr-TR);
 * ham metin Claude'a kısa bir "temizle/çevir" isteğiyle gider (araç yok, tek tur, hızlı model) ve imlecin olduğu yere yazılır.
 *
 * - "resmi" / "İngilizce": bir sonraki konuşmanın nasıl yazılacağını seçer (yeniden basınca kapanır).
 * - Konuşmanın ardından "daha kısa yap" gibi kısa bir komut söylenirse alandaki son metin değiştirilir; eski hâli
 *   [ActionJournal]'a ("keyboard" kaydı) yazılır.
 * - "geri al": son yazılanı siler, ya da son düzeltmeden önceki metni geri getirir.
 *
 * Gizlilik: şifre alanlarında mikrofon hiç açılmaz, alandaki metin okunmaz, Claude'a hiçbir şey gitmez.
 * Alandaki metin yalnızca sözlü düzeltme istendiğinde okunur. Temizleme isteği kısa zaman aşımıyla gider;
 * yetişmezse ham metin yazılır.
 */
class JarvisKeyboardService : InputMethodService() {

    private var status: TextView? = null
    private var mic: TextView? = null
    private var formalBtn: TextView? = null
    private var englishBtn: TextView? = null
    private var undoBtn: TextView? = null

    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var busy = false
    private var sensitive = false
    private var mode = KeyboardLogic.Mode.CLEAN
    /** Alan değişince artar; geç gelen cevap yanlış alana yazılmasın. */
    private var fieldToken = 0

    private var lastInserted = ""
    private var lastReplacedOld: String? = null
    private var lastEntryId = 0L

    // ---------- Arayüz ----------

    override fun onCreateInputView(): View {
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        fun button(text: String, onClick: () -> Unit) = TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(px(12), 0, px(12), 0)
            minHeight = px(44)
            background = pill(0xFF2A2A33.toInt())
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, px(44), 1f).apply { setMargins(px(3), 0, px(3), 0) }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF15151A.toInt())
            setPadding(px(6), px(6), px(6), px(6))
        }
        status = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFFB8B8C4.toInt())
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f).apply { setMargins(px(4), 0, px(4), 0) }
        }
        mic = button("🎤") { onMicClick() }.also { it.background = pill(0xFFD97757.toInt()) }
        formalBtn = button("resmi") { toggleMode(KeyboardLogic.Mode.FORMAL) }
        englishBtn = button("İngilizce") { toggleMode(KeyboardLogic.Mode.ENGLISH) }
        undoBtn = button("geri al") { onUndoClick() }
        val switch = button("⌨") { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() }
        (switch.layoutParams as LinearLayout.LayoutParams).weight = 0.6f
        listOf(status!!, mic!!, formalBtn!!, englishBtn!!, undoBtn!!, switch).forEach(row::addView)
        refreshUi()
        return row
    }

    private fun pill(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = 40f }

    private fun refreshUi() {
        status?.text = when {
            sensitive -> "Şifre alanı: Jarvis kapalı"
            listening -> "Dinliyorum… (bitirmek için tekrar bas)"
            busy -> "Yazılıyor…"
            else -> statusText
        }
        mic?.alpha = if (sensitive) 0.35f else 1f
        mic?.text = if (listening) "⏹" else "🎤"
        formalBtn?.background = pill(if (mode == KeyboardLogic.Mode.FORMAL) 0xFF3D7A5A.toInt() else 0xFF2A2A33.toInt())
        englishBtn?.background = pill(if (mode == KeyboardLogic.Mode.ENGLISH) 0xFF3D7A5A.toInt() else 0xFF2A2A33.toInt())
        formalBtn?.alpha = if (sensitive) 0.35f else 1f
        englishBtn?.alpha = if (sensitive) 0.35f else 1f
        undoBtn?.alpha = if (sensitive) 0.35f else 1f
    }

    private var statusText = "Mikrofona bas, konuş"

    private fun say(text: String) { statusText = text; refreshUi() }

    private fun toggleMode(m: KeyboardLogic.Mode) {
        if (sensitive) return
        mode = if (mode == m) KeyboardLogic.Mode.CLEAN else m
        say(when (mode) {
            KeyboardLogic.Mode.FORMAL -> "Sonraki konuşma resmi Türkçe yazılacak"
            KeyboardLogic.Mode.ENGLISH -> "Sonraki konuşma İngilizce yazılacak"
            else -> "Mikrofona bas, konuş"
        })
    }

    // ---------- Alan yaşam döngüsü ----------

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (!restarting) {
            fieldToken++
            lastInserted = ""
            lastReplacedOld = null
            lastEntryId = 0
            stopListening(cancel = true)
        }
        sensitive = attribute == null || KeyboardLogic.isPasswordField(attribute.inputType)
        if (sensitive) stopListening(cancel = true)
        refreshUi()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        stopListening(cancel = true)
    }

    override fun onDestroy() {
        stopListening(cancel = true)
        super.onDestroy()
    }

    // ---------- Ses ----------

    private fun onMicClick() {
        if (sensitive) { say("Şifre alanında Jarvis çalışmaz"); return }
        if (busy) return
        if (listening) { recognizer?.stopListening(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            say("Mikrofon izni gerekli; açılan ekranda izin ver")
            startActivity(Intent(this, KeyboardPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { say("Bu telefonda ses tanıma servisi yok"); return }
        val token = fieldToken
        val rec = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = rec
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                listening = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                releaseRecognizer()
                if (token != fieldToken || sensitive) { refreshUi(); return }
                if (spoken.isEmpty()) { say("Duyamadım, tekrar dene"); return }
                process(spoken, token)
            }

            override fun onError(error: Int) {
                listening = false
                releaseRecognizer()
                FeatureLog.record("keyboard", false, FeatureLog.VOICE)
                say(when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Duyamadım, tekrar dene"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mikrofon izni yok"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Ses tanıma için internet gerekli"
                    else -> "Ses tanınamadı (kod $error)"
                })
            }

            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "tr-TR")
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        listening = true
        rec.startListening(intent)
        refreshUi()
    }

    private fun stopListening(cancel: Boolean) {
        if (recognizer != null) { if (cancel) recognizer?.cancel() else recognizer?.stopListening() }
        releaseRecognizer()
        listening = false
        refreshUi()
    }

    private fun releaseRecognizer() {
        try { recognizer?.destroy() } catch (e: Exception) {}
        recognizer = null
    }

    // ---------- Yazma ----------

    /** Konuşulan metni işler: sözlü düzeltme mi, yeni yazı mı karar verir; Claude turunu arka planda yapar. */
    private fun process(spoken: String, token: Int) {
        val ic = currentInputConnection ?: run { say("Yazı alanı yok"); return }
        val m = mode
        // Alan metni yalnızca sözlü düzeltmede okunur
        val target = if (KeyboardLogic.looksLikeInstruction(spoken)) rewriteTarget(ic) else null
        busy = true
        refreshUi()
        Thread {
            val app = applicationContext
            val started = System.currentTimeMillis()
            var ok = true
            var fallback = false
            val result: String = try {
                val client = VoiceSession.client(app)
                val names = KeyboardLogic.extractNames(memoryTexts(app))
                val out = if (target != null) {
                    client.complete(Config.MEMORY_MODEL, KeyboardLogic.rewriteSystem(names), KeyboardLogic.rewriteUser(target, spoken),
                        maxTokens = 600, connectTimeoutMs = 2_000, readTimeoutMs = 4_000)
                } else {
                    client.complete(Config.MEMORY_MODEL, KeyboardLogic.system(m, names), spoken,
                        maxTokens = 400, connectTimeoutMs = 2_000, readTimeoutMs = 4_000)
                }
                KeyboardLogic.tidy(out).ifBlank { throw IllegalStateException("boş cevap") }
            } catch (e: Exception) {
                AppLog.log("Klavye temizleme başarısız: ${e.message}")
                ok = false
                fallback = true
                spoken
            }
            val ms = System.currentTimeMillis() - started
            mainHandler.post {
                busy = false
                if (token != fieldToken || sensitive) { refreshUi(); return@post }
                commit(result, target, fallback)
                FeatureLog.record("keyboard", ok, FeatureLog.VOICE)
                collectCommitments(result)
                if (m != KeyboardLogic.Mode.CLEAN && target == null) mode = KeyboardLogic.Mode.CLEAN
                say(if (fallback) "Temizlenemedi, ham metin yazıldı" else if (ms > 2500) "Yazıldı (${ms / 1000} sn sürdü)" else "Yazıldı")
            }
        }.start()
    }

    /**
     * Söz defteri: yazılan metinden yalnızca söz gibi duran cümleler gece turu için saklanır (gerisi hiçbir yere yazılmaz).
     * Şifre alanında ve kayıt dışı modda çalışmaz.
     */
    private fun collectCommitments(text: String) {
        try {
            val app = applicationContext
            if (sensitive || com.emir.watchbttest.tools.OffRecord.isOn(app)) return
            com.emir.watchbttest.commitments.CommitmentInbox.get(app).addFrom("klavye", text)
        } catch (e: Exception) {
            AppLog.log("Söz cümlesi saklanamadı: ${e.message}")
        }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** Değiştirilecek metin: seçili yazı; yoksa az önce yazdığımız; o da yoksa imleçten önceki satır. */
    private fun rewriteTarget(ic: InputConnection): String? {
        ic.getSelectedText(0)?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        val before = ic.getTextBeforeCursor(2000, 0)?.toString() ?: return null
        if (lastInserted.isNotEmpty() && before.endsWith(lastInserted)) return lastInserted
        val line = before.substringAfterLast('\n').takeLast(500)
        return line.takeIf { it.isNotBlank() }
    }

    private fun commit(text: String, target: String?, fallback: Boolean) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        try {
            if (target != null && !fallback) {
                val selected = ic.getSelectedText(0)?.toString().orEmpty()
                if (selected.isEmpty()) {
                    val before = ic.getTextBeforeCursor(target.length, 0)?.toString().orEmpty()
                    if (before != target) { say("Metin değişmiş, düzeltme yapılmadı"); return }
                    ic.deleteSurroundingText(target.length, 0)
                }
                ic.commitText(text, 1)
                val entry = ActionJournal.init(applicationContext).record(
                    "keyboard", "Klavyeyle yazılan metin sözlü komutla değiştirildi (${target.length} → ${text.length} karakter)",
                    JSONObject().put("old", target.take(MAX_JOURNAL_CHARS)).put("new", text.take(MAX_JOURNAL_CHARS))
                )
                lastEntryId = entry.id
                lastReplacedOld = target
                lastInserted = text
            } else if (target == null) {
                val prev = ic.getTextBeforeCursor(1, 0)?.toString().orEmpty()
                val piece = if (prev.isNotEmpty() && !prev.last().isWhitespace()) " $text" else text
                ic.commitText(piece, 1)
                lastInserted = piece
                lastReplacedOld = null
                lastEntryId = 0
            } else {
                // Düzeltme isteği Claude'a ulaşamadı: alandaki metne dokunma
                say("Düzeltme yapılamadı, tekrar dene")
            }
        } finally {
            ic.endBatchEdit()
        }
    }

    private fun onUndoClick() {
        if (sensitive || busy) return
        val ic = currentInputConnection ?: return
        val last = lastInserted
        if (last.isEmpty()) { say("Geri alınacak bir şey yok"); return }
        val before = ic.getTextBeforeCursor(last.length, 0)?.toString().orEmpty()
        if (before != last) { say("Metin değişmiş, geri alınamadı"); return }
        ic.beginBatchEdit()
        try {
            ic.deleteSurroundingText(last.length, 0)
            val old = lastReplacedOld
            if (old != null) {
                ic.commitText(old, 1)
                if (lastEntryId > 0) ActionJournal.init(applicationContext).markUndone(lastEntryId)
                say("Eski metin geri geldi")
            } else {
                say("Yazılan silindi")
            }
        } finally {
            ic.endBatchEdit()
        }
        lastInserted = ""
        lastReplacedOld = null
        lastEntryId = 0
    }

    /** Özel adları ayıklamak için hafıza metinleri: kalıcı bilgiler, görüşme notları ve not dosyaları (kısaltılmış). */
    private fun memoryTexts(app: android.content.Context): List<String> {
        val out = mutableListOf<String>()
        try {
            out += Memory.facts()
            out += Memory.noteList()
            val mem = MemoryTool.init(app)
            mem.listFiles().take(8).forEach { (path, _) -> mem.readFile(path)?.take(3000)?.let(out::add) }
        } catch (e: Exception) {
            AppLog.log("Klavye hafıza okuyamadı: ${e.message}")
        }
        return out
    }

    companion object {
        private const val MAX_JOURNAL_CHARS = 2000
    }
}
