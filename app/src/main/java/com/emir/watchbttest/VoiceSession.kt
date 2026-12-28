package com.emir.watchbttest

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.emir.watchbttest.ideas.IdeaInbox
import com.emir.watchbttest.tools.AlarmTool
import com.emir.watchbttest.tools.CreateIssueTool
import com.emir.watchbttest.tools.DelegateTaskTool
import com.emir.watchbttest.tools.EndCallTool
import com.emir.watchbttest.tools.ListProjectsTool
import com.emir.watchbttest.tools.ReadReportTool
import com.emir.watchbttest.tools.SaveIdeaTool
import com.emir.watchbttest.tools.RememberTool
import com.emir.watchbttest.tools.ForgetTool
import com.emir.watchbttest.tools.CancelTaskTool
import com.emir.watchbttest.tools.GetPullRequestsTool
import com.emir.watchbttest.tools.MergePullRequestTool
import com.emir.watchbttest.tools.GetIdeasTool
import com.emir.watchbttest.tools.IdeaFeedbackTool
import com.emir.watchbttest.tools.MissedNotificationsTool
import com.emir.watchbttest.tools.SearchNotificationsTool
import com.emir.watchbttest.tools.MusicTool
import com.emir.watchbttest.tools.AddEventTool
import com.emir.watchbttest.tools.DeleteEventTool
import com.emir.watchbttest.tools.ListEventsTool
import com.emir.watchbttest.tools.TimerTool
import com.emir.watchbttest.tools.ExplainJobTool
import com.emir.watchbttest.tools.MarkReviewAskedTool
import com.emir.watchbttest.tools.OpenFilePartTool
import com.emir.watchbttest.tools.ToolRegistry
import com.emir.watchbttest.tools.WeatherTool
import com.emir.watchbttest.usage.FeatureLog
import com.emir.watchbttest.voice.LiveBridge
import com.emir.watchbttest.voice.LiveVoice
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Sesli sohbet döngüsü: dinle -> Claude'a sor -> cevabı cümle cümle oku -> tekrar dinle.
 *
 * Bütün durum ana iş parçacığında değişir; Claude istekleri arka planda çalışır ve
 * sonuçlarını ana iş parçacığına gönderir. Her soru bir "tur" numarası alır; eski
 * turlardan gelen geç cevaplar yok sayılır.
 */
object VoiceSession {

    /** true ise bir sonraki cevaplanan Claude araması sohbeti başlatır. */
    @Volatile
    var armed = false

    @Volatile
    var active = false
        private set

    /** Yazılı sohbetten "beni ara" ile geçilirse konuşmanın devamı; bir sonraki görüşmeye taşınır. */
    @Volatile
    var handoff: Pair<Long, List<JSONObject>>? = null

    private val main = Handler(Looper.getMainLooper())
    private val tr = Locale("tr", "TR")

    private lateinit var app: Context
    private lateinit var speaker: Speaker
    private lateinit var claude: ClaudeClient
    private lateinit var music: MusicTool
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var emptyTries = 0
    private val history = ArrayList<JSONObject>()
    /** Bu görüşmenin modeli: başta seçilir, ortada değişmez. */
    private val modelChoice = ModelChoice()

    // ---- Tur durumu (yalnızca ana iş parçacığı) ----
    private var turn = 0
    private var pendingUtterances = 0
    private var answerDone = false
    private var fillerSaid = false
    private var utteranceSeq = 0
    private var hangUpAfterTurn = false
    /** Ölçüm: ses tanıma Emir'in sustuğunu bildirdiği an (ms); ilk ses çıkınca süre FeatureLog'a yazılır. */
    private var heardEndAt = 0L
    private val answer = StringBuilder()

    // ---- Canlı ses (deneme, varsayılan kapalı; bkz. voice/LiveVoice.kt) ----
    private var live: LiveVoice? = null
    private var liveBridge: LiveBridge? = null
    private var liveReady = false

    // ---- Onay bekleyen işlem ----
    private var pendingConfirm: CompletableFuture<Boolean>? = null

    private val beep: ToneGenerator? by lazy {
        try { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70) } catch (e: Exception) { null }
    }

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        speaker = Speaker(app, onStart = { id -> main.post { onUtteranceStart(id) } }) { id -> main.post { onUtteranceDone(id) } }
        music = MusicTool(app)
        IdeaInbox.init(app)
        Memory.init(app)
        val memoryTool = com.emir.watchbttest.tools.MemoryTool.init(app)
        Usage.init(app)
        com.emir.watchbttest.tools.MailAuth.init(app)
        com.emir.watchbttest.usage.FeatureLog.init(app)
        val journal = com.emir.watchbttest.tools.ActionJournal.init(app)
        claude = ClaudeClient(
            { Keys.claude },
            ToolRegistry(
                listOf(
                    WeatherTool(), music, TimerTool(app), AlarmTool(app),
                    GetIdeasTool(), com.emir.watchbttest.tools.ListInternshipsTool(), com.emir.watchbttest.tools.MailSearchTool(), com.emir.watchbttest.tools.MailReadTool(), com.emir.watchbttest.tools.InternshipRepliesTool(app), CreateIssueTool(), IdeaFeedbackTool(), memoryTool, GetPullRequestsTool(), MergePullRequestTool(),
                    DelegateTaskTool(), ListProjectsTool(), ReadReportTool(), SaveIdeaTool(),
                    RememberTool(), ForgetTool(), com.emir.watchbttest.tools.UndoDreamTool(), CancelTaskTool(), com.emir.watchbttest.tools.CreateRepoTool(), com.emir.watchbttest.tools.ScheduleCallTool(app),
                    ExplainJobTool { claude }, com.emir.watchbttest.tools.AnswerJobTool(), OpenFilePartTool(app), MarkReviewAskedTool(), com.emir.watchbttest.tools.SaveJobLessonTool(),
                    com.emir.watchbttest.tools.StartWebJobTool(), com.emir.watchbttest.tools.JobStatusTool(), com.emir.watchbttest.tools.JobNoteTool(), com.emir.watchbttest.tools.JobStopTool(), com.emir.watchbttest.tools.JobRecapTool(app),
                    MissedNotificationsTool(app), SearchNotificationsTool(app), com.emir.watchbttest.tools.PastConversationTool(), com.emir.watchbttest.tools.FactoryTool(app), com.emir.watchbttest.tools.FactoryBuildTool(app), com.emir.watchbttest.tools.ReadAttachedFileTool(app),
                    ListEventsTool(app), AddEventTool(app), DeleteEventTool(app),
                    com.emir.watchbttest.tools.AddCourseTool(app) { claude }, com.emir.watchbttest.tools.QuizMeTool(app) { claude },
                    com.emir.watchbttest.tools.AnswerQuestionTool(app) { claude }, com.emir.watchbttest.tools.WeakTopicsTool(app),
                    com.emir.watchbttest.tools.KeyboardTool(), com.emir.watchbttest.tools.PanelSetTool(app), com.emir.watchbttest.tools.PanelAddRowTool(app), com.emir.watchbttest.tools.PanelClearTool(app),
                    com.emir.watchbttest.tools.SpendSummaryTool(app), com.emir.watchbttest.tools.SubscriptionsTool(app), com.emir.watchbttest.tools.MakeDocumentTool(app),
                    com.emir.watchbttest.tools.HandCreateTool(app), com.emir.watchbttest.tools.HandRunTool(app), com.emir.watchbttest.tools.HandListTool(app), com.emir.watchbttest.tools.HandDeleteTool(app),
                    com.emir.watchbttest.tools.CommitmentListTool({ com.emir.watchbttest.commitments.CommitmentStore.get(app) }),
                    com.emir.watchbttest.tools.CommitmentAddTool({ com.emir.watchbttest.commitments.CommitmentStore.get(app) }, { journal }),
                    com.emir.watchbttest.tools.CommitmentCloseTool({ com.emir.watchbttest.commitments.CommitmentStore.get(app) }, { journal }),
                    com.emir.watchbttest.tools.CommitmentPostponeTool({ com.emir.watchbttest.commitments.CommitmentStore.get(app) }, { journal }),
                    com.emir.watchbttest.tools.PrepAnswerTool({ com.emir.watchbttest.prep.PrepStore.get(app) }),
                    com.emir.watchbttest.tools.UndoLastTool({ journal }, { ToolRegistry.current }, { com.emir.watchbttest.learning.MisunderstandingLog.get(app) }),
                    com.emir.watchbttest.tools.ReportMisunderstandingTool({ com.emir.watchbttest.learning.MisunderstandingLog.get(app) }),
                    com.emir.watchbttest.tools.RuleDecisionTool({ com.emir.watchbttest.learning.RuleBook.get(app) }), com.emir.watchbttest.tools.ChangesTodayTool({ journal }),
                    com.emir.watchbttest.tools.EventRuleAddTool(app), com.emir.watchbttest.tools.EventStatusTool(app),
                    EndCallTool { main.post { hangUpAfterTurn = true } }
                ),
                Config.WEB_SEARCH_MAX_USES,
                { com.emir.watchbttest.tools.HandTools.dynamic(app) },
                { Config.ToolDrawer.enabled(app) }
            )
        )
        claude.contextNote = { Memory.context() + com.emir.watchbttest.learning.RuleBook.get(app).let { r -> r.pendingNote().let { if (it.isBlank()) "" else " $it" } } }
        claude.rulesNote = { com.emir.watchbttest.learning.RuleBook.get(app).promptBlock() }
        com.emir.watchbttest.usage.FeatureLog.setKnownTools(claude.toolNames())
    }

    private val ready get() = ::app.isInitialized

    /** Sesli ve yazılı kanalın ortak Claude istemcisi (aynı araçlar, aynı hafıza). */
    fun client(context: Context): ClaudeClient {
        init(context)
        return claude
    }

    fun nextVoice() = main.post { if (ready) speaker.nextVoice() }

    fun nextRate() = main.post { if (ready) speaker.nextRate() }

    // ---------- Oturum ----------

    fun start() = main.post {
        if (!ready || active) return@post
        armed = false
        active = true
        turn++
        history.clear()
        emptyTries = 0
        hangUpAfterTurn = false
        music.clearPending()
        AppLog.log("=== Sohbet başladı ===")
        Usage.beginSession()
        modelChoice.reset()
        WatchLink.model(ModelChoice.watchLabel(modelChoice.model))
        WatchLink.status("Görüşme sürüyor")
        // Saatin ses kanalının oturması için kısa bir bekleme
        main.postDelayed({
            if (active) {
                routeAudioToWatch()
                watchDevices(true)
                val pitch = IdeaInbox.takePitch()
                val carried = handoff?.takeIf { System.currentTimeMillis() - it.first < HANDOFF_MS }?.second
                handoff = null
                if (pitch == null && carried == null && Config.Live.usable(app)) {
                    // Canlı ses açık: selam ve dinleme canlı modelde. Fikir/devam görüşmeleri her zamanki döngüyle yürür.
                    startLive()
                } else if (pitch == null && carried != null) {
                    // Yazışmadan geçildi: konuşmanın devamı
                    history.addAll(carried)
                    modelChoice.reset(startLocked = true) // devralınan konuşma hızlı modelle sürdü; ortada geçilmez
                    trimHistory()
                    say("Yazışmamıza devam edelim, dinliyorum.", ID_LISTEN)
                } else if (pitch != null) {
                    // Claude seni bir fikir için aradı: selam yerine fikri kendisi anlatır
                    AppLog.log("Fikir anlatılıyor: ${pitch.optString("title")}")
                    ask(IdeaInbox.pitchPrompt(pitch))
                } else {
                    AppLog.log("Karşılama okunuyor.")
                    say("Merhaba, dinliyorum.", ID_LISTEN)
                }
            }
        }, 1200)
    }

    fun stop() = main.post {
        if (!active) return@post
        active = false
        turn++ // akmakta olan cevabı geçersiz kıl
        listening = false
        recognizer?.destroy()
        recognizer = null
        speaker.stop()
        pendingConfirm?.complete(false)
        pendingConfirm = null
        live?.let { l ->
            live = null
            l.stop()
            // Hafıza özeti ve kullanım etiketi için canlı görüşmenin metni geçmişe girer
            liveBridge?.transcript()?.let { history.addAll(it) }
        }
        liveBridge?.reset()
        liveReady = false
        watchDevices(false)
        AppLog.log("=== Sohbet bitti ===")
        Usage.endSession(
            history.firstOrNull { it.optString("role") == "user" && !it.optString("content").startsWith("[") }
                ?.optString("content") ?: if (history.isNotEmpty()) "Claude'un araması" else ""
        )
        Memory.summarizeAsync(ArrayList(history), claude)
        updateMemoryAsync(ArrayList(history))
        WatchLink.status("Hazır")
        WatchLink.model("")
        WatchLink.cost()
        main.postDelayed({ releaseAudio() }, 300)
        // İstenen şarkı varsa görüşme kapandıktan sonra çal
        main.postDelayed({ music.playPending() }, 900)
    }

    /**
     * Görüşme kapanırken kısa, sessiz bir son tur: Claude yalnızca memory aracıyla notları günceller.
     * Başka araç çalışmaz (onlyTools), hiçbir şey sese gitmez; hata olursa sadece günlüğe yazılır.
     */
    private fun updateMemoryAsync(hist: List<JSONObject>) {
        // Emir hiç konuşmadıysa not edilecek bir şey yok
        if (hist.none { it.optString("role") == "user" && !it.optString("content").startsWith("[") }) return
        val msgs = JSONArray(hist).put(
            JSONObject().put("role", "user").put(
                "content",
                "[Sistem: Görüşme kapanıyor. Konuşulanlardan kararları, Emir'in tercihlerini ve bekleyen işleri memory aracıyla " +
                    "/memories altındaki notlara kısaca yaz ya da güncelle; gerekirse eski notları düzelt. Başka bir şey yapma. " +
                    "Yazacak yeni bir şey yoksa hiçbir şey yazma. Cevap olarak sadece 'tamam' de.]"
            )
        )
        thread(name = "memory-update") {
            try {
                claude.ask(msgs, object : ClaudeClient.Listener {
                    override fun onSentence(text: String) {}
                    override fun onToolStart(name: String) {}
                    override fun onRetryWait(seconds: Int) {}
                    override fun confirm(question: String) = false
                }, onlyTools = setOf("memory"))
                AppLog.log("Hafıza notları güncellendi.")
            } catch (e: Exception) {
                AppLog.log("Hafıza güncellenemedi: ${e.message}")
            }
        }
    }

    /** Aramayı kapatır; bu da [stop]'u tetikler. */
    private fun hangUp() {
        if (FakeCallService.current != null) CallControl.hangUp() else stop()
    }

    // ---------- Konuşma (TTS) ----------

    /** Tek seferlik konuşma (öncekileri keser). Bittiğinde [id]'ye göre davranılır. */
    private fun say(text: String, id: String) {
        if (!speaker.speak(text, id, flush = true)) onUtteranceDone(id)
    }

    /** Cevap cümlesini sıraya ekler. */
    private fun speakChunk(myTurn: Int, text: String) {
        if (!active || myTurn != turn) return
        val clean = text.replace(Regex("\\[İşlem kaydı:[^\\]]*\\]?"), "").replace(Regex("[*#_`]"), "").trim()
        if (clean.isEmpty()) return
        pendingUtterances++
        if (!speaker.speak(clean, "t${myTurn}_${utteranceSeq++}")) pendingUtterances--
    }

    private fun onUtteranceDone(id: String) {
        when {
            id == ID_BYE -> hangUp()
            id == ID_LISTEN -> if (active) listen()
            id.startsWith("t") -> {
                val t = id.removePrefix("t").substringBefore("_").toIntOrNull()
                if (t == turn) {
                    pendingUtterances = (pendingUtterances - 1).coerceAtLeast(0)
                    checkTurnEnd()
                }
            }
        }
    }

    /** Okunacak bir şey kalmadıysa sıradaki adıma geç. */
    private fun checkTurnEnd() {
        if (!active || pendingUtterances > 0) return
        if (pendingConfirm != null) {
            if (!listening) listen() // onay sorusu okundu, cevabı dinle
            return
        }
        if (!answerDone) return
        answerDone = false
        if (hangUpAfterTurn || music.pending != null) {
            hangUpAfterTurn = false
            hangUp()
        } else listen()
    }

    // ---------- Dinleme (ses tanıma) ----------

    private fun listen() {
        if (!active) return
        if (!SpeechRecognizer.isRecognitionAvailable(app)) {
            AppLog.log("Bu telefonda ses tanıma servisi yok (Google uygulaması gerekli).")
            return
        }
        recognizer?.destroy()
        listening = true
        recognizer = SpeechRecognizer.createSpeechRecognizer(app).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    beep?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
                }

                override fun onResults(results: Bundle?) {
                    listening = false
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    onHeard(text)
                }

                override fun onError(error: Int) {
                    listening = false
                    if (!active) return
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        emptyTries++
                        when {
                            pendingConfirm != null -> answerConfirm(false)
                            emptyTries >= 3 -> say("Bir şey duyamadım, kapatıyorum.", ID_BYE)
                            else -> listen()
                        }
                    } else {
                        AppLog.log("Ses tanıma hatası: ${recognizerError(error)}")
                        val wait = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 2000L else 1000L
                        main.postDelayed({ if (active && !listening) listen() }, wait)
                    }
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { main.post { markHeardEnd() } }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                // Sustuktan yaklaşık 1 sn sonra bitir
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
            })
        }
    }

    private fun onHeard(text: String) {
        if (!active) return
        if (text.isBlank()) {
            listen()
            return
        }
        emptyTries = 0
        AppLog.log("Sen: $text")

        if (pendingConfirm != null) {
            answerConfirm(isYes(text))
            return
        }

        WatchLink.record('U', text)
        if (isGoodbye(text)) {
            say("Görüşürüz!", ID_BYE)
            return
        }
        reflexOrAsk(text)
    }

    /**
     * Önce refleks katmanı: net bir tek adımlık komutsa Claude'a gitmeden araçla çalıştırıp hemen söyler.
     * Eşleşme yoksa ya da refleks başarısız olursa her zamanki gibi Claude'a gider.
     */
    private fun reflexOrAsk(text: String) {
        val m = Reflex.match(text)
        if (m == null) {
            ask(text)
            return
        }
        turn++
        val myTurn = turn
        pendingUtterances = 0
        answerDone = false
        fillerSaid = false
        answer.setLength(0)
        thread(name = "reflex-turn-$myTurn") {
            val reply = try {
                Reflex.run(app, m, com.emir.watchbttest.usage.FeatureLog.VOICE)
            } catch (e: Exception) {
                null
            }
            main.post {
                if (!active || myTurn != turn) return@post
                if (reply == null) {
                    ask(text) // refleks tutmadı: Claude'a bırak
                    return@post
                }
                // Claude bir sonraki turda görsün: konuşma kopmasın, işi tekrarlamasın
                history.add(JSONObject().put("role", "user").put("content", text))
                history.add(JSONObject().put("role", "assistant").put("content", reply.speech + Reflex.actionNote(m, reply)))
                trimHistory()
                answer.append(reply.speech)
                WatchLink.record('C', reply.speech)
                speakChunk(myTurn, reply.speech)
                answerDone = true
                checkTurnEnd()
            }
        }
    }

    // ---------- Canlı ses ----------

    private fun startLive() {
        val bridge = LiveBridge(
            reflex = { text ->
                Reflex.match(text)?.let { m -> Reflex.run(app, m, FeatureLog.VOICE)?.speech }
            },
            askClaude = { msgs, l -> claude.ask(msgs, l) },
            isYes = { isYes(it) },
            // Onay cevabı kısa olur ("evet", "hayır yapma"); uzun cümle yeni bir istektir
            isConfirmAnswer = { it.trim().split(Regex("\\s+")).size <= 4 }
        )
        liveBridge = bridge
        liveReady = false
        val v = LiveVoice(app, bridge, object : LiveVoice.Listener {
            override fun onReady() { main.post { liveReady = true } }

            override fun onInterrupted() {
                // Emir araya girdi: eski Speaker sırası da kalmasın
                main.post { speaker.stop() }
            }

            override fun onEnded(reason: String, longJob: Boolean) {
                main.post {
                    live = null
                    if (!active) return@post
                    if (!liveReady) {
                        // Hiç bağlanamadı: her zamanki sesli döngüye dön
                        AppLog.log("Canlı ses açılamadı ($reason); normal sesle devam.")
                        say("Canlı ses açılamadı, normal sesle devam ediyorum. Dinliyorum.", ID_LISTEN)
                    } else {
                        hangUp()
                    }
                }
            }
        })
        live = v
        AppLog.log("Canlı ses açık: bu görüşme canlı modelle yürüyor.")
        v.start(Config.Live.apiKey(app))
    }

    /** Ses tanıma Emir'in sustuğunu bildirdi; ilk ses çıkınca süre ölçülür. */
    private fun markHeardEnd() {
        heardEndAt = System.currentTimeMillis()
    }

    private fun onUtteranceStart(id: String) {
        val t = heardEndAt
        if (t == 0L || !id.startsWith("t")) return
        heardEndAt = 0
        FeatureLog.recordMetric(FeatureLog.M_FIRST_SOUND, System.currentTimeMillis() - t, FeatureLog.ENGINE_CLASSIC)
    }

    // ---------- Claude'a soru ----------

    private fun ask(text: String) {
        turn++
        val myTurn = turn
        pendingUtterances = 0
        answerDone = false
        fillerSaid = false
        answer.setLength(0)

        history.add(JSONObject().put("role", "user").put("content", text))
        trimHistory()
        val msgs = JSONArray(history)
        val started = System.currentTimeMillis()
        val model = modelChoice.forTurn(text, com.emir.watchbttest.usage.FeatureLog.VOICE)
        WatchLink.model(ModelChoice.watchLabel(model))

        thread(name = "claude-turn-$myTurn") {
            var actions: List<String> = emptyList()
            val error = try {
                actions = claude.ask(msgs, listenerFor(myTurn), model = model)
                null
            } catch (e: Exception) {
                e
            }
            main.post { finishTurn(myTurn, error, System.currentTimeMillis() - started, actions) }
        }
    }

    private fun finishTurn(myTurn: Int, error: Exception?, elapsedMs: Long, actions: List<String>) {
        if (!active || myTurn != turn) return
        if (error != null) AppLog.log("Claude hatası: ${error.message}")
        // Claude bazen işlem notunu taklit edip cevaba yazıyor; geçmişe ve günlüğe temiz cevap girsin
        val reply = answer.toString().replace(Regex("\\[İşlem kaydı:[^\\]]*\\]?"), "").trim()

        if (reply.isEmpty()) {
            // Cevapsız soruyu geçmişten çıkar ki sonraki istekler bozulmasın
            if (history.lastOrNull()?.optString("role") == "user") history.removeAt(history.lastIndex)
            if (error != null) speakChunk(myTurn, spokenError(error))
        } else {
            // Yapılan işlemleri de sakla: yoksa Claude sonraki turda "alarmı kurmamışım" sanıp tekrar kurar
            val note = if (actions.isEmpty()) "" else "\n[İşlem kaydı: ${actions.joinToString(" | ")}]"
            history.add(JSONObject().put("role", "assistant").put("content", reply + note))
            AppLog.log("Claude ($elapsedMs ms): $reply")
            Notifier.showReply(app, reply)
            WatchLink.record('C', reply)
        }
        answerDone = true
        checkTurnEnd()
    }

    private fun listenerFor(myTurn: Int) = object : ClaudeClient.Listener {
        override fun onSentence(text: String) {
            main.post {
                if (myTurn == turn) {
                    answer.append(text).append(' ')
                    speakChunk(myTurn, text)
                }
            }
        }

        override fun onToolStart(name: String) {
            main.post {
                if (myTurn == turn && !fillerSaid && answer.isEmpty()) {
                    fillerSaid = true
                    speakChunk(myTurn, if (name == "web_search") "Bir bakayım." else "Hemen bakıyorum.")
                }
            }
        }

        override fun onRetryWait(seconds: Int) {
            main.post {
                if (myTurn == turn && answer.isEmpty()) {
                    speakChunk(myTurn, "Biraz yoğunluk var, birkaç saniye bekliyorum.")
                }
            }
        }

        override fun confirm(question: String): Boolean {
            val f = CompletableFuture<Boolean>()
            main.post {
                if (!active || myTurn != turn) {
                    f.complete(false)
                } else {
                    pendingConfirm = f
                    speakChunk(myTurn, question)
                }
            }
            return try {
                f.get(45, TimeUnit.SECONDS)
            } catch (e: Exception) {
                main.post { if (pendingConfirm === f) pendingConfirm = null }
                false
            }
        }
    }

    private fun answerConfirm(yes: Boolean) {
        val f = pendingConfirm ?: return
        pendingConfirm = null
        AppLog.log(if (yes) "Onaylandı." else "Onaylanmadı.")
        f.complete(yes)
    }

    // ---------- Yardımcılar ----------

    /** Geçmişi sınırla; ilk mesajın her zaman kullanıcıdan olmasını sağla. */
    private fun trimHistory() {
        val max = Config.HISTORY_TURNS * 2
        while (history.size > max) history.removeAt(0)
        while (history.isNotEmpty() && history[0].optString("role") != "user") history.removeAt(0)
    }

    private fun spokenError(e: Exception): String {
        val m = e.message.orEmpty()
        return when {
            m.contains("kredi") -> "API kredin bitmiş görünüyor. Konsoldan kredi yüklemen gerekiyor."
            m.contains("401") || m.contains("anahtar") -> "API anahtarında bir sorun var."
            m.contains("bağlantı") -> "İnternete ulaşamadım. Telefonun bağlantısını kontrol eder misin?"
            else -> "Claude'a şu an ulaşamadım. Bir daha sorar mısın?"
        }
    }

    private fun isGoodbye(text: String): Boolean {
        val t = text.lowercase(tr).trim().trimEnd('.', '!')
        return t in setOf("kapat", "aramayı kapat", "telefonu kapat", "bitir", "bay bay") ||
            listOf("görüşürüz", "hoşça kal", "güle güle").any { t.contains(it) }
    }

    internal fun isYes(text: String): Boolean {
        val t = text.lowercase(tr)
        if (listOf("hayır", "yapma", "iptal", "istemiyorum", "vazgeç").any { t.contains(it) }) return false
        return listOf("evet", "onay", "tamam", "olur", "yap", "kabul").any { t.contains(it) }
    }

    /**
     * Görüşme bitince ses yönlendirmesini bırakır. Bırakılmazsa telefon "hâlâ görüşmede" sanıp
     * saate/kulaklığa yönlendirilmiş kalır ve telefonun başka hiçbir yerinden ses gelmez.
     */
    /**
     * "Ses takıldı" butonu: açık kalmış Claude aramasını kapatır, ses yönlendirmesini bırakır ve
     * durumu günlüğe yazar (sorunun kaynağını görmek için).
     */
    fun fixStuckAudio(context: Context) {
        if (!::app.isInitialized) app = context.applicationContext
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val modeName = when (am.mode) {
            AudioManager.MODE_NORMAL -> "normal"; AudioManager.MODE_IN_CALL -> "telefon görüşmesi"
            AudioManager.MODE_IN_COMMUNICATION -> "internet görüşmesi"; AudioManager.MODE_RINGTONE -> "çalıyor"
            else -> "kod ${am.mode}"
        }
        val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.communicationDevice?.productName?.toString() ?: "yok" else "?"
        AppLog.log("Ses durumu: mod=$modeName, iletişim cihazı=$dev, Claude araması=${if (FakeCallService.current != null) "açık" else "yok"}, " +
            "medya sesi=${am.getStreamVolume(AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}")
        stop()
        FakeCallService.current?.hangUp()
        releaseAudio()
        AppLog.log("Ses sıfırlandı. Hâlâ ses yoksa bu satırların ekran görüntüsünü at.")
    }

    fun releaseAudio() {
        if (!::app.isInitialized) return
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.clearCommunicationDevice()
            am.mode = AudioManager.MODE_NORMAL
            AppLog.log("Ses yönlendirmesi bırakıldı.")
        } catch (e: Exception) {
            AppLog.log("Ses bırakılamadı: ${e.message}")
        }
    }

    /**
     * Sesi doğru cihaza verir. Eskiden ilk bulunan Bluetooth ses cihazı seçiliyordu: arabada telefon hem arabaya
     * hem saate bağlıyken bazen saat seçiliyor, Emir'in sesi arabanın mikrofonundan alınmıyordu; iki cihaz
     * arasında gidip gelince de ses kopuyordu. Artık sıra: araba > saat > diğer Bluetooth > hoparlör.
     * Görüşme sürerken cihaz bağlanır ya da koparsa (arabaya binince/inince) ses kendiliğinden yeniden yönlendirilir.
     */
    private fun routeAudioToWatch() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val devices = am.availableCommunicationDevices
        val bt = devices.filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
        val car = bt.firstOrNull { isCar(it) }
        val watch = bt.firstOrNull { it !== car && isWatch(it) } ?: bt.firstOrNull { it !== car }
        val target = car ?: watch
        AppLog.log("Ses cihazları: " + devices.joinToString { "${it.productName}(${it.type})" } +
            " → seçilen: ${target?.productName ?: "hoparlör"}" + if (car != null) " [araba]" else "")
        if (target != null && am.communicationDevice?.id == target.id) return
        val ok = target != null && try { am.setCommunicationDevice(target) } catch (e: Exception) { false }
        if (ok) {
            AppLog.log(if (target === car) "Ses arabaya yönlendirildi." else "Ses saate yönlendirildi.")
            currentRoute = target?.id ?: -1
            return
        }
        val speaker = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        // Bluetooth yok: telefonla konuşuluyor. Yönü Android'in arama sistemine de söyle (ikisi çekişince ses
        // kayboluyordu) ve görüşme sesi kısıksa aç.
        try {
            @Suppress("DEPRECATION")
            FakeCallService.current?.setAudioRoute(android.telecom.CallAudioState.ROUTE_SPEAKER)
        } catch (e: Exception) { }
        val onSpeaker = speaker != null && try { am.setCommunicationDevice(speaker) } catch (e: Exception) { false }
        try {
            val s = AudioManager.STREAM_VOICE_CALL
            val max = am.getStreamMaxVolume(s)
            val cur = am.getStreamVolume(s)
            AppLog.log("Görüşme sesi: $cur/$max")
            if (cur < max * 6 / 10) am.setStreamVolume(s, max * 8 / 10, 0)
        } catch (e: Exception) { }
        currentRoute = speaker?.id ?: -1
        val why = if (target == null) "Saat ya da araba Bluetooth ses cihazı olarak bağlı değil (Bluetooth açık mı?)"
        else "Ses ${target.productName} cihazına yönlendirilemedi"
        val msg = "$why; ses ${if (onSpeaker) "telefonun hoparlöründen" else "telefondan"} çıkıyor."
        AppLog.log(msg)
    }

    private var currentRoute = -1

    /** Görüşme sürerken Bluetooth cihazı gelir ya da giderse sesi yeniden yönlendirir (yarım saniye bekleyerek). */
    private val rerouteRunnable = Runnable { if (active) routeAudioToWatch() }
    private val deviceWatcher = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            if (active && added.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }) {
                main.removeCallbacks(rerouteRunnable); main.postDelayed(rerouteRunnable, 600)
            }
        }
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (active && removed.any { it.id == currentRoute }) {
                AppLog.log("Ses cihazı koptu (${removed.joinToString { it.productName }}), yeniden yönlendiriliyor.")
                main.removeCallbacks(rerouteRunnable); main.postDelayed(rerouteRunnable, 600)
            }
        }
    }

    private fun watchDevices(on: Boolean) {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        try {
            if (on) am.registerAudioDeviceCallback(deviceWatcher, main) else am.unregisterAudioDeviceCallback(deviceWatcher)
        } catch (e: Exception) { }
        if (!on) { main.removeCallbacks(rerouteRunnable); currentRoute = -1 }
    }

    /** Arabanın Bluetooth'u mu? Önce cihazın Bluetooth sınıfına, olmazsa adına bakar. */
    private fun isCar(d: AudioDeviceInfo): Boolean {
        val cls = try {
            @Suppress("DEPRECATION", "MissingPermission")
            android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(d.address)?.bluetoothClass?.deviceClass
        } catch (e: Exception) { null }
        if (cls == android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
            cls == android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE) return true
        val n = d.productName.toString().lowercase(Locale.ROOT)
        return listOf("car", "auto", "sync", "uconnect", "araba", "multimedia", "radio", "bmw", "audi", "mercedes",
            "toyota", "renault", "fiat", "ford", "hyundai", "kia", "honda", "volkswagen", "vw ", "opel", "peugeot", "citroen",
            "skoda", "seat", "dacia", "nissan", "togg", "tesla", "volvo", "mazda", "chevrolet").any { n.contains(it) }
    }

    private fun isWatch(d: AudioDeviceInfo): Boolean {
        val n = d.productName.toString().lowercase(Locale.ROOT)
        return listOf("watch", "gt 3", "gt3", "huawei").any { n.contains(it) }
    }

    private fun recognizerError(e: Int) = when (e) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "internet"
        SpeechRecognizer.ERROR_AUDIO -> "ses kaydı"
        SpeechRecognizer.ERROR_CLIENT -> "istemci"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "meşgul"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "izin"
        SpeechRecognizer.ERROR_SERVER -> "sunucu"
        else -> "kod $e"
    }

    private const val ID_LISTEN = "listen"
    private const val ID_BYE = "bye"
    private const val HANDOFF_MS = 5 * 60_000L
}
