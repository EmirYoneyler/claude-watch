package com.emir.watchbttest.prep

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.emir.watchbttest.AppLog
import com.emir.watchbttest.Briefing
import com.emir.watchbttest.ClaudeClient
import com.emir.watchbttest.Config
import com.emir.watchbttest.Notifier
import com.emir.watchbttest.Usage
import com.emir.watchbttest.VoiceSession
import com.emir.watchbttest.commitments.CommitmentStore
import com.emir.watchbttest.tools.Mail
import com.emir.watchbttest.tools.MailAuth
import com.emir.watchbttest.tools.OffRecord
import com.emir.watchbttest.usage.FeatureLog
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Akşam 20:00 "yarına hazırlık turu". Yarının etkinliklerine bakar; her biri için kişi/konu çıkarır, son 14 günün
 * iletilerinin (yalnızca üst bilgi + kısa önizleme) ve o kişiye verilmiş açık sözlerin özetini TEK Claude çağrısına verir.
 * Gerçek bir eksik bulunursa yalnızca BİLDİRİM gönderir (arama yok, dış gönderim yok); bulunmazsa sessiz kalır ve sabah
 * brifingine tek satır düşer.
 */
class PrepWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val app = applicationContext
        if (!PrepStore.get(app).enabled()) return Result.success()
        return try {
            val r = PrepRunner.run(app, VoiceSession.client(app))
            AppLog.log("Hazırlık turu: ${r.message}")
            Result.success()
        } catch (e: Exception) {
            AppLog.log("Hazırlık turu başarısız: ${e.message}")
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val NAME = "prep_evening"

        /** Günlük periyodik iş, 20:00. Varsa dokunmaz (saat kaymaz). */
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<PrepWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(Briefing.delayUntil(20, 0), TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

object PrepRunner {

    class Result(val message: String, val notified: Boolean)

    /** Turu çalıştırır; arka plan iş parçacığında çağrılır. */
    fun run(context: Context, claude: ClaudeClient, now: Long = System.currentTimeMillis()): Result {
        val app = context.applicationContext
        val store = PrepStore.get(app)
        FeatureLog.init(app)
        MailAuth.init(app)
        if (OffRecord.isOn(app)) return Result("Kayıt dışı mod açık; tur atlandı.", false)

        val events = tomorrowEvents(app, now) ?: return Result("Takvim izni yok; tur atlandı.", false)
        if (events.isEmpty()) {
            store.record(0, 0, false, "", 0)
            return Result("Yarın etkinlik yok.", false)
        }

        val open = CommitmentStore.get(app).open().map { PrepLogic.Promise(it.to, it.what, it.due) }
        val mailOn = MailAuth.isConnected
        val dossiers = events.take(PrepLogic.MAX_EVENTS).map { e ->
            // Önce kişi/konu çıkar (posta aramasına gerek var mı), sonra ileti ara
            val probe = PrepLogic.dossier(e, emptyList(), open)
            val mails = if (mailOn) mailsFor(probe) else emptyList()
            PrepLogic.dossier(e, mails, open)
        }
        val material = dossiers.filter { it.hasMaterial }
        if (material.isEmpty()) {
            store.record(events.size, 0, false, "", 0)
            return Result("${events.size} etkinlik için ilgili ileti ya da söz yok; sessiz.", false)
        }

        Usage.beginDream()
        val raw = try {
            claude.complete(Config.MEMORY_MODEL, PrepLogic.SYSTEM, PrepLogic.userPrompt(material, now), 400)
        } finally {
            Usage.endDream()
        }
        val verdict = PrepLogic.parse(raw)
        val threshold = store.threshold()
        if (!PrepLogic.shouldNotify(verdict, threshold)) {
            store.record(events.size, material.size, false, "", 0)
            return Result("${material.size} etkinlik incelendi; eksik yok, sessiz.", false)
        }
        val v = verdict!!
        store.record(events.size, material.size, true, v.sentence, v.confidence)
        FeatureLog.record("prep_uyari", true, FeatureLog.TEXT)
        Notifier.showPrep(app, v.sentence)
        return Result("Uyarı gönderildi: ${v.sentence}", true)
    }

    /** İletinin yalnızca üst bilgisi ve önizlemesi; hata (posta bağlı değil, ağ) turu bozmaz. */
    private fun mailsFor(d: PrepLogic.Dossier): List<PrepLogic.MailItem> {
        val q = PrepLogic.mailQuery(d.people, d.topics) ?: return emptyList()
        return try {
            Mail.search(q, PrepLogic.MAX_MAILS_PER_EVENT).map { m ->
                val p = m.optJSONObject("payload")
                PrepLogic.MailItem(
                    Mail.line(Mail.header(p, "Date"), 16),
                    PrepLogic.displayName(Mail.header(p, "From")),
                    Mail.header(p, "Subject"),
                    m.optString("snippet")
                )
            }
        } catch (e: Exception) {
            AppLog.log("Hazırlık turu: posta okunamadı (${e.message})")
            emptyList()
        }
    }

    /** Yarının etkinlikleri (yalnızca başlık ve saat); izin yoksa null. */
    internal fun tomorrowEvents(app: Context, now: Long): List<PrepLogic.Event>? {
        if (app.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
        val (start, end) = PrepLogic.tomorrowRange(now)
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, start)
            ContentUris.appendId(it, end)
        }.build()
        val utcDay = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val wantDay = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .apply { timeZone = com.emir.watchbttest.commitments.CommitmentLogic.ISTANBUL }.format(java.util.Date(start))
        val out = ArrayList<PrepLogic.Event>()
        return try {
            app.contentResolver.query(
                uri,
                arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY),
                null, null, "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { c ->
                while (c.moveToNext() && out.size < 20) {
                    val title = c.getString(0).orEmpty().trim().take(80)
                    if (title.isEmpty()) continue
                    val begin = c.getLong(1)
                    val allDay = c.getInt(2) == 1
                    // Tüm gün etkinlikleri UTC gece yarısı tutulur; gün UTC'ye göre eşleşmeli
                    if (allDay && utcDay.format(java.util.Date(begin)) != wantDay) continue
                    out += PrepLogic.Event(title, begin, allDay)
                }
            }
            out
        } catch (e: Exception) {
            null
        }
    }
}
