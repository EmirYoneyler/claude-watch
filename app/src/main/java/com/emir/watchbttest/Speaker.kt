package com.emir.watchbttest

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

/**
 * Sesli okuma (TTS). Google'ın doğal sesli motorunu tercih eder, Türkçe sesleri
 * kaliteye göre sıralar; seçilen ses ve hız kaydedilir.
 */
class Speaker(
    context: Context,
    private val onStart: (utteranceId: String) -> Unit = {},
    private val onDone: (utteranceId: String) -> Unit
) {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("claude_voice", Context.MODE_PRIVATE)
    private val tr = Locale("tr", "TR")
    private val rates = floatArrayOf(1.0f, 1.15f, 1.3f, 1.45f, 1.6f)

    private var tts: TextToSpeech? = null
    private var ready = false
    private var voices: List<Voice> = emptyList()
    private var voiceIndex = 0
    private var rateIndex = 2

    init {
        tts = TextToSpeech(app, { status -> onInit(status) }, GOOGLE_TTS)
    }

    private var lastRestart = 0L

    /** Okuma motoru ölmüşse (Google TTS güncellendi ya da telefon kapattı) yeniden kurar. */
    private fun restart() {
        if (System.currentTimeMillis() - lastRestart < 10_000) return
        lastRestart = System.currentTimeMillis()
        AppLog.log("Sesli okuma motoru hazır değil; yeniden başlatılıyor.")
        ready = false
        try { tts?.shutdown() } catch (e: Exception) { }
        tts = TextToSpeech(app, { status -> onInit(status) }, GOOGLE_TTS)
    }

    private fun onInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            AppLog.log("Sesli okuma motoru başlatılamadı.")
            return
        }
        val r = t.setLanguage(tr)
        val hasTurkish = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED

        voices = t.voices.orEmpty()
            .filter {
                it.locale.language == "tr" &&
                    !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
            }
            .sortedWith(compareByDescending<Voice> { it.quality }.thenByDescending { it.isNetworkConnectionRequired })
        val saved = prefs.getString(KEY_VOICE, null)
        voiceIndex = voices.indexOfFirst { it.name == saved }.coerceAtLeast(0)
        voices.getOrNull(voiceIndex)?.let { t.voice = it }
        rateIndex = prefs.getInt(KEY_RATE, 2).coerceIn(0, rates.size - 1)
        t.setSpeechRate(rates[rateIndex])

        // Görüşme ses kanalından (saatin hoparlöründen) çalsın
        t.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                utteranceId?.let(onStart)
            }

            override fun onDone(utteranceId: String?) {
                utteranceId?.let(onDone)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                utteranceId?.let(onDone)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                AppLog.log("Sesli okuma hatası (kod $errorCode).")
                utteranceId?.let(onDone)
            }
        })
        ready = true
        AppLog.log(
            "Sesli okuma hazır: ${t.defaultEngine}, Türkçe ${if (hasTurkish) "var" else "YOK (Google TTS'ten Türkçe sesi indir)"}, " +
                "${voices.size} Türkçe ses, hız ${rates[rateIndex]}x"
        )
    }

    /** Sıraya ekler (flush=false) ya da öncekileri kesip hemen okur (flush=true). */
    fun speak(text: String, utteranceId: String, flush: Boolean = false): Boolean {
        val t = tts
        if (t == null || !ready) { restart(); return false }
        val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val ok = t.speak(text, mode, null, utteranceId) == TextToSpeech.SUCCESS
        if (!ok) { AppLog.log("Sesli okuma başlatılamadı."); restart() }
        return ok
    }

    fun stop() {
        tts?.stop()
    }

    fun nextVoice() {
        val t = tts ?: return
        if (voices.isEmpty()) {
            AppLog.log("Türkçe ses bulunamadı.")
            return
        }
        voiceIndex = (voiceIndex + 1) % voices.size
        val v = voices[voiceIndex]
        t.voice = v
        prefs.edit().putString(KEY_VOICE, v.name).apply()
        AppLog.log("Ses ${voiceIndex + 1}/${voices.size}: ${v.name}")
        speak(SAMPLE, "sample", flush = true)
    }

    fun nextRate() {
        val t = tts ?: return
        rateIndex = (rateIndex + 1) % rates.size
        t.setSpeechRate(rates[rateIndex])
        prefs.edit().putInt(KEY_RATE, rateIndex).apply()
        AppLog.log("Konuşma hızı: ${rates[rateIndex]}x")
        speak(SAMPLE, "sample", flush = true)
    }

    private companion object {
        const val GOOGLE_TTS = "com.google.android.tts"
        const val KEY_VOICE = "voice"
        const val KEY_RATE = "rate"
        const val SAMPLE = "Merhaba Emir, ben Claude. Sesim şimdi böyle."
    }
}
