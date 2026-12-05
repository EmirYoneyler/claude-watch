package com.emir.watchbttest.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns

/**
 * Seçilen / paylaşılan bir Uri'yi okuyup depoya ekler. Dosya seçici (OpenDocument) ve Paylaş menüsü
 * izin istemeden verilen geçici okuma hakkıyla çalışır; depolama izni gerekmez. Arka plan iş parçacığında çağır.
 */
object FileIntake {
    class Outcome(val file: AttachedFile?, val error: String?)

    fun add(context: Context, uri: Uri, mimeHint: String? = null): Outcome {
        val app = context.applicationContext
        var name = "dosya"
        var size: Long? = null
        try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        } catch (e: Exception) { /* ad alınamazsa varsayılan kalır */ }
        val mime = mimeHint ?: try { app.contentResolver.getType(uri) } catch (e: Exception) { null }
        val r = try {
            FileReader.read(name, mime, size) { app.contentResolver.openInputStream(uri) }
        } catch (e: SecurityException) {
            ReadResult.Rejected("Dosyaya erişim izni yok.")
        }
        return when (r) {
            is ReadResult.Ok -> Outcome(AttachedFileStore.get(app).add(r), null)
            is ReadResult.Rejected -> Outcome(null, r.reason)
        }
    }
}
