package com.emir.watchbttest

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.emir.watchbttest.usage.FeatureLog
import com.emir.watchbttest.usage.FeatureReport
import java.util.concurrent.TimeUnit

/** Haftada bir özellik karnesini (yalnızca araç adı ve sayılar) idea-scout reposuna yazar. */
class FeatureReportWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result = try {
        FeatureLog.init(applicationContext)
        val err = FeatureReport.publish()
        AppLog.log("Özellik karnesi: ${err ?: "yazıldı"}")
        if (err != null && err.contains("HTTP") && runAttemptCount < 2) Result.retry() else Result.success()
    } catch (e: Exception) {
        AppLog.log("Özellik karnesi başarısız: ${e.message}")
        if (runAttemptCount < 2) Result.retry() else Result.success()
    }

    companion object {
        private const val NAME = "feature_report_weekly"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<FeatureReportWorker>(7, TimeUnit.DAYS)
                .setInitialDelay(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
