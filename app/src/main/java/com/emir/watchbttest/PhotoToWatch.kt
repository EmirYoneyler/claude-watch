package com.emir.watchbttest

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.min

/**
 * Telefondaki bir fotoğrafı saat ekranına göre (466x466) küçültüp ortalar ve Wear Engine ile
 * saate gönderir. Saat uygulaması dosya gelince tam ekran gösterir.
 */
object PhotoToWatch {

    // Saat (lite wearable) PNG/JPEG dosyasını çizemiyor; kendi ham resim biçimini (.bin) istiyor:
    //   u32 LE 256 (ARGB8888) | u32 LE genişlik + (yükseklik << 16) | piksel başına B,G,R,A
    // (ace-loader lite-image2bin.js ile aynı). 320x320 ≈ 400 KB, Bluetooth'ta birkaç saniye.
    private const val SIZE = 320

    fun send(context: Context, uri: Uri) {
        val app = context.applicationContext
        if (!WatchLink.isConnected) {
            WatchLink.autoConnect(app)
            toast(app, "Saat bağlanıyor, birkaç saniye sonra tekrar dene.")
            return
        }
        toast(app, "Fotoğraf saate gönderiliyor...")
        thread(name = "photo-to-watch") {
            try {
                val file = prepare(app, uri)
                AppLog.log("Saate fotoğraf gönderiliyor (${file.length() / 1024} KB)...")
                WatchLink.sendPhoto(file) { ok, info ->
                    AppLog.log(if (ok) "Fotoğraf saate gönderildi." else "Fotoğraf gönderilemedi: $info")
                    // Saat dosya olayında yalnızca klasörü (internal://app/) veriyor; adı ayrıca bildir
                    if (ok) WatchLink.photoName(file.name)
                    toast(app, if (ok) "Fotoğraf saatte" else "Fotoğraf gönderilemedi")
                }
            } catch (e: Exception) {
                AppLog.log("Fotoğraf hazırlanamadı: ${e.message}")
                toast(app, "Fotoğraf açılamadı")
            }
        }
    }

    /** Fotoğrafı döndürür (EXIF), kare içine sığdırır, saatin ham resim biçiminde kaydeder. */
    private fun prepare(context: Context, uri: Uri): File {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= SIZE || bounds.outHeight / (sample * 2) >= SIZE) sample *= 2
        val raw = resolver.openInputStream(uri).use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("resim çözülemedi")

        val rotation = try {
            resolver.openInputStream(uri).use { s ->
                when (ExifInterface(s!!).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }
        } catch (e: Exception) {
            0f
        }

        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        val m = Matrix()
        val w = if (rotation % 180f == 0f) raw.width else raw.height
        val h = if (rotation % 180f == 0f) raw.height else raw.width
        // Kırpmadan sığdır: dikey ekran görüntüleri (harita vb.) bütün görünsün, kenarlar siyah kalır
        val scale = min(SIZE.toFloat() / w, SIZE.toFloat() / h)
        m.postTranslate(-raw.width / 2f, -raw.height / 2f)
        m.postRotate(rotation)
        m.postScale(scale, scale)
        m.postTranslate(SIZE / 2f, SIZE / 2f)
        canvas.drawBitmap(raw, m, Paint(Paint.FILTER_BITMAP_FLAG))
        raw.recycle()

        val dir = File(context.cacheDir, "watch-photos").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        // Her seferinde yeni ad: saat aynı adlı eski dosyayı gösterip durmasın
        val file = File(dir, "photo_${System.currentTimeMillis() / 1000}.bin")
        file.writeBytes(toLiteBin(out))
        out.recycle()
        return file
    }

    /** Bitmap -> saatin ham resim biçimi (8 B başlık + BGRA). */
    private fun toLiteBin(bmp: Bitmap): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val buf = java.nio.ByteBuffer.allocate(8 + px.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buf.putInt(256)
        buf.putInt(w + (h shl 16))
        for (c in px) {           // Android: 0xAARRGGBB
            buf.put((c and 0xff).toByte())            // B
            buf.put(((c shr 8) and 0xff).toByte())    // G
            buf.put(((c shr 16) and 0xff).toByte())   // R
            buf.put(((c ushr 24) and 0xff).toByte())  // A
        }
        return buf.array()
    }

    private fun toast(context: Context, text: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }
}

/** Galeriden "Paylaş -> Saate gönder". Ekran göstermez; fotoğrafı gönderip kapanır. */
class ShareToWatchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (intent.action == Intent.ACTION_SEND && uri != null) {
            WatchLink.init(this)
            PhotoToWatch.send(this, uri)
        }
        finish()
    }
}
