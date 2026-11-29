package com.emir.watchbttest.hands

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.usage.FeatureLog
import com.emir.watchbttest.widgets.Panel
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Ellerin uygulama içi bağlantısı: ortak depo, çalıştırıcı ve "çalıştır + sonucu kaydet" yolu. */
object Hands {

    @Volatile private var store: HandStore? = null
    @Volatile private var runner: HandRunner? = null
    private val runLock = Any()

    fun store(app: Context): HandStore =
        store ?: synchronized(this) {
            store ?: HandStore(File(app.applicationContext.filesDir, "hands")).also { store = it }
        }

    private fun runner(app: Context): HandRunner =
        runner ?: synchronized(this) {
            runner ?: HandRunner(AndroidJsEngine(app), { url, domains -> HandHttp.get(url, domains) }).also { runner = it }
        }

    /** Bu telefon JS motorunu destekliyor mu? (WebView sürümüne bağlı) */
    fun supported(): Boolean = AndroidJsEngine.isSupported()

    /**
     * Eli çalıştırır, sonucu (son çalışma, hata, panel, depo) kaydeder. Arka planda çağrılır.
     * [auto]: zamanlama ya da sayfadan çalıştırma (araç olarak çağrılırsa karneye ClaudeClient yazar).
     */
    fun run(app: Context, hand: HandStore.Hand, input: JSONObject = JSONObject(), auto: Boolean = false): HandRunner.Result =
        synchronized(runLock) {
            val st = store(app)
            val r = if (!supported()) HandRunner.Result(false, error = "Bu telefonun WebView'i JavaScript motorunu desteklemiyor.")
            else try {
                runner(app).run(hand, input, st.state(hand.name).store)
            } catch (e: Exception) {
                HandRunner.Result(false, error = "El çalışmadı: ${e.message}".take(300))
            }
            st.recordRun(hand.name, r.ok, r.error, r.value, r.panel, r.store)
            if (auto) FeatureLog.record(FeatureLog.HAND_AUTO, r.ok, FeatureLog.TEXT)
            if (!r.ok) AppLog.log("El '${hand.name}' hata: ${r.error}")
            if (r.ok && !r.panel.isNullOrEmpty()) Panel.refreshNow(app)
            r
        }

    /** Zamanı gelmiş (bugün henüz çalışmamış) zamanlı elleri çalıştırır. */
    fun runDue(app: Context): Int {
        val due = store(app).due()
        due.forEach { run(app, it, auto = true) }
        return due.size
    }
}

/** Saatte bir bakar; zamanı gelmiş zamanlı elleri çalıştırır (sonuçlar sabah brifingine ve panele yazılır). */
class HandWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = try {
        FeatureLog.init(applicationContext)
        val n = Hands.runDue(applicationContext)
        if (n > 0) AppLog.log("Zamanlı eller çalıştı: $n")
        Result.success()
    } catch (e: Exception) {
        AppLog.log("Zamanlı eller çalışmadı: ${e.message}")
        Result.success()
    }

    companion object {
        private const val NAME = "hands_due"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<HandWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
