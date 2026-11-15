package com.emir.watchbttest

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Gece 03:00 civarı çalışan "rüya" turu. Eskiden "şarjda ve cihaz boşta" şartı vardı; Xiaomi'de cihaz
 * boşta durumu neredeyse hiç oluşmadığı için tur hiç çalışmıyordu. Artık yalnızca internet şartı var.
 */
class DreamWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result = try {
        val r = Dream.run(applicationContext, VoiceSession.client(applicationContext))
        AppLog.log("Rüya: ${r.message}")
        Result.success()
    } catch (e: Exception) {
        AppLog.log("Rüya turu başarısız: ${e.message}")
        if (runAttemptCount < 2) Result.retry() else Result.success()
    }

    companion object {
        private const val NAME = "dream_nightly"

        /** Günlük periyodik işi kurar (varsa dokunmaz, yani saat kayması olmaz). */
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<DreamWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(Dream.delayUntilThree(), TimeUnit.MILLISECONDS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                ).build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
