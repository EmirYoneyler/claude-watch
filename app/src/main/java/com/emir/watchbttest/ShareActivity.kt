package com.emir.watchbttest

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.emir.watchbttest.tools.MemoryTool
import kotlin.concurrent.thread

/**
 * Paylaş menüsü -> "Jarvis'e kaydet". Şeffaf, ekran açmayan aktivite: içeriği memories/saved/ altına
 * not olarak yazar, bildirim gösterir ve kapanır. Görseller saklanmaz (yalnızca "görsel paylaşıldı" notu);
 * link içeriği çekilmez. Özet ve etiketi ayrı bir Worker ([SavedNoteWorker]) üretir.
 */
class ShareActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext
        val source = sourceApp()
        val text = buildNoteText(intent)
        Notifier.createChannels(app)
        if (text.isNullOrBlank()) {
            finish()
            return
        }
        // Dosya yazımı ana iş parçacığını tutmasın; bildirim ve kapanış hemen olur
        thread(name = "share-save") {
            val path = try {
                MemoryTool.init(app).saveShared(source, text)
            } catch (e: Exception) {
                AppLog.log("Paylaşılan not yazılamadı: ${e.message}")
                null
            }
            if (path != null) {
                Notifier.showSaved(app, "Jarvis'e kaydedildi", text.lineSequence().first().take(80))
                if (!text.startsWith(IMAGE_NOTE)) SavedNoteWorker.enqueue(app, path)
            } else {
                Notifier.showSaved(app, "Kaydedilemedi", "Hafıza dolu ya da içerik geçersiz.")
            }
        }
        finish()
    }

    private fun sourceApp(): String {
        val ref = if (Build.VERSION.SDK_INT >= 22) referrer else null
        return ref?.takeIf { it.scheme == "android-app" }?.host ?: callingPackage ?: "bilinmiyor"
    }

    companion object {
        const val IMAGE_NOTE = "Görsel paylaşıldı (saklanmadı)"

        /** Paylaşılan içerikten not metni: yazı/URL, yoksa görsel için kısa bir not. */
        fun buildNoteText(intent: Intent): String? {
            if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) return null
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
            val body = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
                ?: intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)?.joinToString("\n"))?.toString()?.trim().orEmpty()
            val text = if (subject.isNotEmpty() && body.isNotEmpty() && subject != body) "$subject\n$body" else body.ifEmpty { subject }
            if (text.isNotBlank()) return text
            if (intent.type?.startsWith("image/") == true) {
                val n = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                    (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))?.size ?: 1
                } else 1
                return "$IMAGE_NOTE: $n görsel"
            }
            return null
        }
    }
}
