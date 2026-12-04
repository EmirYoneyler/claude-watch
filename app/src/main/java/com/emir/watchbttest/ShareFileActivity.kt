package com.emir.watchbttest

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.emir.watchbttest.files.FileIntake
import kotlin.concurrent.thread

/**
 * Paylaş menüsü -> "Jarvis'e dosya". Şeffaf, ekranı olmayan aktivite: paylaşılan metin dosyasını okur,
 * Dosyalar sayfasına ekler ve bildirimle haber verir. Okuma izni paylaşan uygulamanın verdiği geçici haktır.
 */
class ShareFileActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext
        Notifier.createChannels(app)
        val uris = streams(intent).take(3)
        val type = intent.type
        if (uris.isEmpty()) { finish(); return }
        thread(name = "share-file") {
            uris.forEach { uri ->
                val r = try { FileIntake.add(app, uri, type?.takeIf { it != "*/*" }) } catch (e: Exception) {
                    AppLog.log("Paylaşılan dosya eklenemedi: ${e.message}")
                    FileIntake.Outcome(null, "Dosya okunamadı.")
                }
                if (r.file != null) Notifier.showSaved(app, "Jarvis'e eklendi", r.file.name)
                else Notifier.showSaved(app, "Dosya eklenemedi", r.error ?: "")
            }
        }
        finish()
    }

    companion object {
        fun streams(intent: Intent): List<Uri> {
            if (intent.action == Intent.ACTION_SEND) {
                val u = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                return listOfNotNull(u)
            }
            if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                return (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)) ?: emptyList()
            }
            return emptyList()
        }
    }
}
