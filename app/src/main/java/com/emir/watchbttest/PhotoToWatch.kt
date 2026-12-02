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
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.max

/**
 * Telefondan saate fotoğraf.
 *
 * - Gönderilen fotoğraflar telefonda saklanır (son [KEEP] tane, en uzun kenar [STORE_MAX]); saatin
 *   depolaması küçük, saatte yalnızca ekrandaki görüntü durur.
 * - Saat zoom/kaydırma isteyince ("VIEW|id|zoom|cx|cy") telefon o bölgeyi keskin olarak yeniden
 *   çizip gönderir; saatin belleği büyük resmi tutmaya yetmiyor.
 * - Saat (lite wearable) PNG/JPEG çizemiyor; kendi ham resim biçimini (.bin) istiyor:
 *   u32 LE 256 (ARGB8888) | u32 LE genişlik + (yükseklik << 16) | piksel başına B,G,R,A
 *   (ace-loader lite-image2bin.js ile aynı). 320x320 ≈ 400 KB, Bluetooth'ta birkaç saniye.
 *
 * Saate giden: "P|dosya|id|zoom|cx|cy" (dosya internal://app/ altına iner), "G|id~etiket;..."
 */
object PhotoToWatch {

    private const val SIZE = 320          // saatte gösterilen kare
    private const val STORE_MAX = 1600    // telefonda saklanan kopyanın en uzun kenarı
    private const val KEEP = 12           // saklanan son fotoğraf sayısı
    private val MONTHS = arrayOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")

    private val busy = AtomicBoolean(false)
    @Volatile private var pending: IntArray? = null     // meşgulken gelen son görünüm isteği
    @Volatile private var pendingId: Long = 0

    /** Telefondan (buton / paylaş): fotoğrafı sakla ve saate tam halini gönder. */
    fun send(context: Context, uri: Uri) {
        val app = context.applicationContext
        if (!WatchLink.isConnected) {
            WatchLink.autoConnect(app)
            toast(app, "Saat bağlanıyor, birkaç saniye sonra tekrar dene.")
            return
        }
        toast(app, "Fotoğraf saate gönderiliyor...")
        thread(name = "photo-store") {
            try {
                val id = store(app, uri)
                render(app, id, 1, 50, 50)
            } catch (e: Exception) {
                AppLog.log("Fotoğraf hazırlanamadı: ${e.message}")
                toast(app, "Fotoğraf açılamadı")
            }
        }
    }

    /** Bellekteki bir resmi (ör. web elinin ekran görüntüsü) saklar ve saate tam halini gönderir. Arka planda çağır. */
    fun sendBytes(context: Context, bytes: ByteArray): Boolean {
        val app = context.applicationContext
        if (!WatchLink.isConnected) {
            WatchLink.autoConnect(app)
            return false
        }
        return try {
            var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
            val longSide = max(bmp.width, bmp.height)
            if (longSide > STORE_MAX) {
                val k = STORE_MAX.toFloat() / longSide
                bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true)
            }
            val id = System.currentTimeMillis()
            File(galleryDir(app), "$id.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            bmp.recycle()
            galleryFiles(app).drop(KEEP).forEach { it.delete() }
            render(app, id, 1, 50, 50)
            true
        } catch (e: Exception) {
            AppLog.log("Ekran görüntüsü saate gönderilemedi: ${e.message}")
            false
        }
    }

    /** Saatten: "VIEW|id|zoom|cx|cy" (cx, cy: 0..100, fotoğrafın yüzdesi). */
    fun view(context: Context, msg: String) {
        val p = msg.split("|")
        val id = p.getOrNull(1)?.toLongOrNull() ?: return
        val zoom = (p.getOrNull(2)?.toIntOrNull() ?: 1).coerceIn(1, 8)
        val cx = (p.getOrNull(3)?.toIntOrNull() ?: 50).coerceIn(0, 100)
        val cy = (p.getOrNull(4)?.toIntOrNull() ?: 50).coerceIn(0, 100)
        thread(name = "photo-view") { render(context.applicationContext, id, zoom, cx, cy) }
    }

    /** Saatten: "GALLERY" -> son fotoğrafların listesi. */
    fun sendGallery(context: Context) {
        val items = galleryFiles(context).joinToString(";") { f ->
            val id = f.nameWithoutExtension.toLong()
            "$id~${label(id)}"
        }
        WatchLink.gallery(items)
    }

    /** Telefonda saklanan son fotoğraflar (kimlik = gönderilme zamanı), en yenisi önce. */
    fun photos(context: Context): List<Pair<Long, File>> =
        galleryFiles(context).map { it.nameWithoutExtension.toLong() to it }

    /** Saklanan bir fotoğrafı saate yeniden (tam hali) gönderir. */
    fun resend(context: Context, id: Long) {
        val app = context.applicationContext
        if (!WatchLink.isConnected) {
            WatchLink.autoConnect(app)
            toast(app, "Saat bağlanıyor, birkaç saniye sonra tekrar dene.")
            return
        }
        toast(app, "Fotoğraf saate gönderiliyor...")
        thread(name = "photo-resend") { render(app, id, 1, 50, 50) }
    }

    fun delete(context: Context, id: Long) = File(galleryDir(context), "$id.jpg").delete()

    private fun galleryDir(context: Context) = File(context.filesDir, "watch-gallery").apply { mkdirs() }

    /** En yeni önce. */
    private fun galleryFiles(context: Context): List<File> =
        (galleryDir(context).listFiles() ?: emptyArray())
            .filter { it.extension == "jpg" && it.nameWithoutExtension.toLongOrNull() != null }
            .sortedByDescending { it.nameWithoutExtension.toLong() }

    fun label(id: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = id }
        return "%d %s %02d:%02d".format(
            c.get(Calendar.DAY_OF_MONTH), MONTHS[c.get(Calendar.MONTH)],
            c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)
        )
    }

    /** Fotoğrafı döndürüp (EXIF) küçültür ve galeriye JPEG olarak kaydeder; kimliğini döndürür. */
    private fun store(context: Context, uri: Uri): Long {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= STORE_MAX) sample *= 2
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
        var bmp = if (rotation != 0f) {
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rotation) }, true)
                .also { if (it !== raw) raw.recycle() }
        } else raw
        val longSide = max(bmp.width, bmp.height)
        if (longSide > STORE_MAX) {
            val k = STORE_MAX.toFloat() / longSide
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true)
        }
        val id = System.currentTimeMillis()
        File(galleryDir(context), "$id.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        galleryFiles(context).drop(KEEP).forEach { it.delete() }
        return id
    }

    /**
     * Saklanan fotoğrafın bir bölgesini SIZE x SIZE olarak çizip saate gönderir.
     * zoom 1: fotoğrafın tamamı kareye sığdırılır; zoom z: en uzun kenarın 1/z'si kadar bir kare,
     * merkezi (cx%, cy%).
     */
    private fun render(context: Context, id: Long, zoom: Int, cx: Int, cy: Int) {
        if (!busy.compareAndSet(false, true)) {
            pending = intArrayOf(zoom, cx, cy)
            pendingId = id
            return
        }
        try {
            val src = File(galleryDir(context), "$id.jpg")
            if (!src.exists()) {
                WatchLink.status("Fotoğraf telefonda yok")
                return
            }
            val img = BitmapFactory.decodeFile(src.path) ?: error("resim çözülemedi")
            val side = max(img.width, img.height) / zoom.toFloat()
            val scale = SIZE / side
            val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.BLACK)
            val m = Matrix()
            m.postTranslate(-img.width * cx / 100f, -img.height * cy / 100f)
            m.postScale(scale, scale)
            m.postTranslate(SIZE / 2f, SIZE / 2f)
            canvas.drawBitmap(img, m, Paint(Paint.FILTER_BITMAP_FLAG))
            img.recycle()

            val dir = File(context.cacheDir, "watch-photos").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            // Her seferinde yeni ad: saat aynı adlı eski dosyayı gösterip durmasın
            val file = File(dir, "p${System.currentTimeMillis() % 100000000}.bin")
            file.writeBytes(toLiteBin(out))
            out.recycle()

            AppLog.log("Saate fotoğraf gönderiliyor (${file.length() / 1024} KB, zoom ${zoom}x)...")
            val done = java.util.concurrent.CountDownLatch(1)
            WatchLink.sendPhoto(file) { ok, info ->
                if (ok) {
                    WatchLink.photoName("${file.name}|$id|$zoom|$cx|$cy")
                } else {
                    AppLog.log("Fotoğraf gönderilemedi: $info")
                    if (zoom == 1) toast(context, "Fotoğraf gönderilemedi")
                }
                done.countDown()
            }
            done.await(60, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: Exception) {
            AppLog.log("Fotoğraf çizilemedi: ${e.message}")
        } finally {
            busy.set(false)
            val next = pending
            if (next != null) {
                pending = null
                render(context, pendingId, next[0], next[1], next[2])
            }
        }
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
