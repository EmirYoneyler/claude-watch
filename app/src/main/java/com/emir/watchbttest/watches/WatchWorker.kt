package com.emir.watchbttest.watches

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.Config
import com.emir.watchbttest.Notifier
import com.emir.watchbttest.Usage
import com.emir.watchbttest.VoiceSession
import com.emir.watchbttest.hands.HandHttp
import com.emir.watchbttest.hands.Hands
import com.emir.watchbttest.ideas.IdeaInbox
import com.emir.watchbttest.tools.ActionJournal
import com.emir.watchbttest.tools.MailAuth
import com.emir.watchbttest.tools.OffRecord
import com.emir.watchbttest.usage.FeatureLog
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Nöbetleri arka planda kontrol eder. WorkManager 30 dakikada bir uyanır (Android'in izin verdiği en sık düzenli aralığa yakın,
 * pil dostu); her nöbet kendi aralığına (en az 60 dakika) göre sıraya girer, zamanı gelmeyen atlanır. Ağ yoksa iş hiç başlamaz.
 * Telefonun uykuda ya da Xiaomi pil kısıtında olması kontrolü geciktirebilir; kesin saat sözü verilmez.
 */
class WatchWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result = try {
        val n = WatchRunner.runDue(applicationContext)
        if (n > 0) AppLog.log("Nöbet: $n nöbet kontrol edildi.")
        Result.success()
    } catch (e: Exception) {
        AppLog.log("Nöbet turu başarısız: ${e.message}")
        Result.success() // bir sonraki periyotta zaten yeniden denenir
    }

    companion object {
        private const val NAME = "watches_periodic"
        private const val NAME_SOON = "watches_soon"
        private val NET = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Periyodik iş; varsa dokunmaz. */
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<WatchWorker>(30, TimeUnit.MINUTES).setConstraints(NET).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        /** Yeni nöbet kurulunca ilk bakışı (taban değer) beklemeden yapmak için tek seferlik iş. */
        fun runSoon(context: Context) {
            val req = OneTimeWorkRequestBuilder<WatchWorker>().setConstraints(NET).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(NAME_SOON, ExistingWorkPolicy.REPLACE, req)
        }
    }
}

/** Gerçek okuma + küçük model + bildirim/arama/günlük. Arka plan iş parçacığında çağrılır. */
object WatchRunner {

    /** Tek turda en çok bu kadar nöbet (WorkManager'ın süre sınırına takılmamak için). */
    private const val MAX_PER_RUN = 5

    fun runDue(app: Context, now: Long = System.currentTimeMillis()): Int {
        val store = WatchStore.get(app)
        store.prune(now)
        if (OffRecord.isOn(app)) return 0 // kayıt dışı modda içerik Claude'a gitmez
        var n = 0
        for (w in store.active(now).filter { WatchLogic.isDue(it, now) }.sortedBy { it.lastCheck }.take(MAX_PER_RUN)) {
            checkOne(app, w.id)
            n++
        }
        return n
    }

    /** [force]: aralığı beklemeden (sayfadaki "Şimdi bak"). Günlük sınır yine geçerlidir. */
    fun checkOne(app: Context, id: Long, force: Boolean = false): WatchEngine.Outcome {
        FeatureLog.init(app)
        MailAuth.init(app)
        Usage.init(app)
        val store = WatchStore.get(app)
        val engine = WatchEngine(store, { read(app, it) }, { system, user -> judge(app, system, user) })
        val out = try { engine.check(id, force) } catch (e: Exception) {
            WatchEngine.Outcome(WatchEngine.Kind.FAILED, "Beklenmedik hata: ${e.message}")
        }
        val w = out.watch ?: return out
        when (out.kind) {
            WatchEngine.Kind.MET -> {
                FeatureLog.record("nobet_tetik", true, FeatureLog.TEXT)
                Notifier.showWatch(app, "Nöbet: " + w.criterion.take(60), out.message)
                ActionJournal.init(app).let { j ->
                    // Yalnızca kayıt: bildirim geri alınamaz, bu yüzden bekleyen geri alma listesine girmesin
                    val e = j.record("nobet_tetik", "Nöbet haber verdi: ${w.criterion.take(80)} — ${out.message.take(80)}",
                        JSONObject().put("op", "event").put("id", w.id))
                    j.markBlocked(e.id)
                }
                if (w.important) callEmir(app, "Nöbet: ${w.criterion.take(80)}. ${out.message}")
                AppLog.log("Nöbet #${w.id} tetiklendi${if (w.important) " (aranıyor)" else ""}.")
            }
            WatchEngine.Kind.FAILED_NOTIFY -> {
                FeatureLog.record("nobet_kontrol_edilemedi", false, FeatureLog.TEXT)
                Notifier.showWatch(app, "Nöbet kontrol edilemedi", "\"${w.criterion.take(70)}\": ${out.message} Nöbet sayfasından bakabilirsin.")
                AppLog.log("Nöbet #${w.id} kontrol edilemedi: ${out.message}")
            }
            WatchEngine.Kind.FAILED -> AppLog.log("Nöbet #${w.id} bu sefer okunamadı: ${out.message}")
            else -> {}
        }
        if (out.kind != WatchEngine.Kind.SKIPPED) FeatureLog.record("nobet_kontrol", out.kind != WatchEngine.Kind.FAILED && out.kind != WatchEngine.Kind.FAILED_NOTIFY, FeatureLog.TEXT)
        return out
    }

    /** Önemli nöbet: Emir'i Claude aramasıyla arar (geri arama ile aynı yol; açmazsa bildirim kalır). */
    private fun callEmir(app: Context, reason: String) {
        Handler(Looper.getMainLooper()).post {
            try {
                IdeaInbox.init(app)
                IdeaInbox.callAbout(
                    JSONObject().put("_kind", "callback").put("id", "nobet-${System.currentTimeMillis()}").put("title", reason),
                    test = true
                )
            } catch (e: Exception) {
                AppLog.log("Nöbet araması başlatılamadı: ${e.message}")
            }
        }
    }

    private fun read(app: Context, w: WatchStore.Watch): WatchPage = when (w.method) {
        WatchStore.HAND -> readHand(app, w)
        else -> readWeb(w)
    }

    /** Herkese açık sayfayı telefon kendisi indirir; yönlendirmeler yalnızca aynı siteye izinlidir. */
    private fun readWeb(w: WatchStore.Watch): WatchPage {
        val host = try { URI(w.target).host.orEmpty().lowercase().removePrefix("www.") } catch (e: Exception) { "" }
        if (host.isBlank()) return WatchPage(false, error = "Nöbetin adresi geçersiz.", fatal = true)
        return try {
            WatchPage(true, WatchLogic.pageText(HandHttp.get(w.target, listOf(host))))
        } catch (e: Exception) {
            val (why, fatal) = WatchLogic.classifyError(e.message)
            WatchPage(false, error = why, fatal = fatal)
        }
    }

    private fun readHand(app: Context, w: WatchStore.Watch): WatchPage {
        val hand = Hands.store(app).get(w.target.removePrefix("el_"))
            ?: return WatchPage(false, error = "'${w.target}' adlı el artık yok.", fatal = true)
        val r = Hands.run(app, hand, JSONObject(), auto = true)
        if (!r.ok) return WatchPage(false, error = "El çalışmadı: ${r.error.take(100)}", fatal = false)
        return WatchPage(true, r.value.take(WatchLogic.PAGE_MAX))
    }

    private fun judge(app: Context, system: String, user: String): WatchJudged {
        var tokens = 0L
        val raw = Usage.separate("👁 Nöbet kontrolü", { tokens = it.tokens }) {
            VoiceSession.client(app).complete(Config.MEMORY_MODEL, system, user, 300)
        }
        return WatchJudged(raw, tokens)
    }
}
