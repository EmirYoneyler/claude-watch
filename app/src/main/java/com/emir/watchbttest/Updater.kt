package com.emir.watchbttest

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.emir.watchbttest.ideas.GitHub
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
                AppLog.log("İndirildi. Açılan ekranda 'Güncelle'ye bas.")
                activity.runOnUiThread { install(activity, file) }
            } catch (e: Exception) {
                AppLog.log("Güncelleme başarısız: ${e.message}")
            }
        }
    }

    /**
     * Özel repodaki sürüm dosyası: GitHub önce geçici bir indirme adresine yönlendirir. O adrese
     * yetki başlığı gönderilmemeli, bu yüzden yönlendirmeyi elle izliyoruz.
     */
    private fun download(context: Context, assetId: Long): File {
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
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "claude-watch.apk")
        conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
        conn.disconnect()
        return out
    }

    private fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
