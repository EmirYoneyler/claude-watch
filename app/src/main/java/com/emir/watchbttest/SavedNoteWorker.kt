package com.emir.watchbttest

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.emir.watchbttest.tools.MemoryTool

/**
 * Paylaşılan bir notu tek seferlik özetler: Claude'dan kısa özet ve 3-5 etiket ister, notun sonuna ekler.
 * İnternet yoksa bekler; hata olursa en çok 2 kez yeniden dener, not özetsiz de geçerlidir.
 */
class SavedNoteWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val path = inputData.getString(KEY_PATH) ?: return Result.success()
        return try {
            val mem = MemoryTool.init(applicationContext)
            val note = mem.readFile(path) ?: return Result.success()
            if (note.contains("\n- özet:")) return Result.success()
            val out = VoiceSession.client(applicationContext)
                .complete(Config.MEMORY_MODEL, SYSTEM, note.take(MemoryTool.MAX_SHARED_CHARS + 500), 300).trim()
            val summary = out.lineSequence().firstOrNull { it.startsWith("ÖZET:") }?.removePrefix("ÖZET:")?.trim().orEmpty()
            val tags = out.lineSequence().firstOrNull { it.startsWith("ETİKETLER:") }?.removePrefix("ETİKETLER:")?.trim().orEmpty()
            if (summary.isNotEmpty()) mem.appendLine(path, "- özet: ${summary.take(300)}")
            if (tags.isNotEmpty()) mem.appendLine(path, "- etiketler: ${tags.take(120)}")
            Result.success()
        } catch (e: Exception) {
            AppLog.log("Kaydedilen not özetlenemedi: ${e.message}")
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val KEY_PATH = "path"
        private const val SYSTEM =
            "Kullanıcının paylaştığı bir notu özetlersin. Link varsa içeriğini bilmediğini unutma; sadece başlık ve URL'den çıkarım yap, uydurma. " +
                "Parola, kod, kart numarası gibi gizli şeyleri yazma. Sadece iki satır döndür, başka hiçbir şey yazma:\n" +
                "ÖZET: <tek kısa Türkçe cümle>\nETİKETLER: <3-5 küçük harfli Türkçe etiket, virgülle ayrılmış>"

        fun enqueue(context: Context, path: String) {
            val req = OneTimeWorkRequestBuilder<SavedNoteWorker>()
                .setInputData(Data.Builder().putString(KEY_PATH, path).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext).enqueue(req)
        }
    }
}
