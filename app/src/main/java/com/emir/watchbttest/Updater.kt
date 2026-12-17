package com.emir.watchbttest

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.pm.PackageInstaller
import com.emir.watchbttest.ideas.GitHub
import com.emir.watchbttest.usage.FeatureLog
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Bilgisayarsız güncelleme: GitHub Actions her kod değişikliğinde uygulamayı derleyip claude-watch'ta
 * "v<sürüm>" adlı bir sürüm (release) yayınlar. Bu sınıf en yeni sürümü kontrol eder, APK'yı indirir ve
 * Android'in kurulum ekranını açar (kurulum için ekranda bir kez "Güncelle"ye basmak gerekir).
 */
object Updater {

    class Release(val version: Int, val notes: String, val assetId: Long)

    private const val PREFS = "updater"

    /** Yeni sürüm varsa döndürür, yoksa null. Arka planda çağır. */
    fun latest(): Release? {
        val res = GitHub.request("GET", "/repos/${Config.UPDATE_REPO}/releases/latest")
        if (!res.ok) {
            AppLog.log("Güncelleme kontrol edilemedi (${res.code}).")
            return null
        }
        val j = JSONObject(res.body)
        val version = j.optString("tag_name").removePrefix("v").toIntOrNull() ?: return null
        val assets = j.optJSONArray("assets") ?: return null
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
        if (version <= BuildConfig.VERSION_CODE) return null
        return Release(version, j.optString("body").lines().firstOrNull().orEmpty().take(120), apk.optLong("id"))
    }

    /** Arka plan kontrolü (bekçiden): yeni sürüm varsa bir kez bildirim gösterir. */
    fun checkInBackground(context: Context) = thread(name = "update-check") {
        try {
            val r = latest() ?: return@thread
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getInt("notified", 0) >= r.version) return@thread
            prefs.edit().putInt("notified", r.version).apply()
            Notifier.showUpdate(context, r.version, r.notes)
        } catch (e: Exception) {
            AppLog.log("Güncelleme kontrolü hatası: ${e.message}")
        }
    }

    /** Ekrandan: kontrol et, varsa indir ve kurulum ekranını aç. */
    fun checkAndInstall(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            AppLog.log("Önce bu uygulamaya 'bilinmeyen uygulamaları yükleme' izni ver, sonra tekrar bas.")
            activity.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
            )
            return
        }
        AppLog.log("Güncelleme kontrol ediliyor... (şu anki sürüm ${BuildConfig.VERSION_CODE})")
        thread(name = "update") {
            try {
                val r = latest()
                if (r == null) {
                    AppLog.log("Uygulama güncel.")
                    return@thread
                }
                AppLog.log("Yeni sürüm ${r.version} indiriliyor...")
                val file = download(activity, r.assetId)
                val head = file.inputStream().use { val b = ByteArray(2); it.read(b); String(b) }
                AppLog.log("İndirildi: ${file.length() / 1024} KB")
                if (head != "PK" || file.length() < 1_000_000) {
                    AppLog.log("İnen dosya uygulama paketi değil, güncelleme iptal.")
                    return@thread
                }
                install(activity, file)
                AppLog.log("Açılan ekranda 'Güncelle'ye bas.")
            } catch (e: Exception) {
                AppLog.log("Güncelleme başarısız: ${e.message}")
                if (e is SecurityException) {
                    onInstallRejected(activity, PackageInstaller.STATUS_FAILURE)
                }
            }
        }
    }

    /** Bilgisayardan kurulum komutu (laptop-runner/adb_kur.py aynı işi yapar; bu, elle yazılacak hali). */
    const val ADB_COMMAND = "python laptop-runner/adb_kur.py"

    /**
     * Yedek yol: sistem kurulumu reddetti (örn. geliştirici doğrulaması engeli). Hatayı özellik
     * karnesine yazar, saate haber verir ve bilgisayardan kurulum komutunu günlüğe bırakır.
     */
    fun onInstallRejected(context: Context, status: Int) {
        try {
            FeatureLog.init(context)
            FeatureLog.record(FeatureLog.UPDATE_FAIL, false, FeatureLog.TEXT)
        } catch (e: Exception) {
            AppLog.log("Karneye yazılamadı: ${e.message}")
        }
        WatchLink.status("Güncelleme kurulamadı, bilgisayardan kur")
        AppLog.log("Bilgisayardan kur: telefonu USB ile bağla, bilgisayarda '$ADB_COMMAND' çalıştır (hata kodu $status).")
    }

    /**
     * Özel repodaki sürüm dosyası: GitHub önce geçici bir indirme adresine yönlendirir. O adrese
     * yetki başlığı gönderilmemeli, bu yüzden yönlendirmeyi elle izliyoruz.
     */
    private fun download(context: Context, assetId: Long): File =
        downloadAsset(assetId, File(File(context.cacheDir, "updates").apply { mkdirs() }, "claude-watch.apk"))

    /** Bir sürüm dosyasını (asset) indirir; özel repoda yönlendirme elle izlenir. */
    fun downloadAsset(assetId: Long, out: File): File {
        val api = (URL("https://api.github.com/repos/${Config.UPDATE_REPO}/releases/assets/$assetId")
            .openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer ${BuildConfig.GITHUB_TOKEN}")
            setRequestProperty("Accept", "application/octet-stream")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        val code = api.responseCode
        val conn = if (code in 300..399) {
            val location = api.getHeaderField("Location") ?: error("indirme adresi gelmedi")
            api.disconnect()
            (URL(location).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
            }
        } else api
        if (conn.responseCode !in 200..299) error("indirme hatası ${conn.responseCode}")
        out.parentFile?.mkdirs()
        conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
        conn.disconnect()
        return out
    }

    /**
     * Android'in kendi kurulum oturumuyla kurar (dosya bağlantısı paylaşmak yerine paketi doğrudan
     * sisteme yazar; Xiaomi'nin "paket geçersiz" hatasını önler). Onay ekranını [UpdateReceiver] açar.
     */
    private fun install(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setAppPackageName(context.packageName) }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            file.inputStream().use { input ->
                s.openWrite("claude-watch.apk", 0, file.length()).use { out ->
                    input.copyTo(out)
                    s.fsync(out)
                }
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java), flags)
            s.commit(pi.intentSender)
        }
    }
}

/** Kurulum oturumunun sonucu: onay gerekiyorsa sistemin "Güncelle" ekranını açar, hatayı günlüğe yazar. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> AppLog.log("Güncelleme kuruldu.")
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                AppLog.log("Güncelleme kurulamadı ($status): $msg")
                // Kullanıcı kendi vazgeçtiyse yedek yola gerek yok; engel/uyumsuzluk/imza sorunlarında var
                if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                    Updater.onInstallRejected(context, status)
                }
            }
        }
    }
}
