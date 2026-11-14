package com.emir.watchbttest

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import com.emir.watchbttest.ideas.GitHub
import org.json.JSONArray
import java.io.File
import kotlin.concurrent.thread

/**
 * Saat uygulamasını bilgisayarsız günceller: GitHub Actions'ın yayınladığı en yeni "watch-v<N>"
 * sürümündeki claudewatch.hap dosyasını telefonun /sdcard/haps klasörüne indirir. Oradan
 * DevEco Assistant ile saate kurulur.
 */
object WatchAppDownloader {

    private const val FILE_NAME = "com.emir.claudewatch-signed.hap"

    fun download(activity: Activity) {
        if (!canWriteSdcard(activity)) {
            requestWrite(activity)
            return
        }
        AppLog.log("Saat uygulamasının son sürümü aranıyor...")
        thread(name = "watch-hap") {
            try {
                val res = GitHub.request("GET", "/repos/${Config.UPDATE_REPO}/releases?per_page=30")
                if (!res.ok) {
                    AppLog.log("Sürümler okunamadı (${res.code}).")
                    return@thread
                }
                val releases = JSONArray(res.body)
                // GitHub listeyi numara sırasıyla vermiyor (watch-v10, watch-v9'dan sonra gelebiliyor):
                // en büyük numaralı saat sürümünü seç
                val rel = (0 until releases.length()).map { releases.getJSONObject(it) }
                    .filter { it.optString("tag_name").startsWith("watch-v") }
                    .maxByOrNull { it.optString("tag_name").removePrefix("watch-v").toIntOrNull() ?: 0 }
                if (rel == null) {
                    AppLog.log("Henüz saat sürümü yayınlanmamış (GitHub'da imza bilgileri eklendi mi?).")
                    return@thread
                }
                val assets = rel.optJSONArray("assets") ?: JSONArray()
                val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .firstOrNull { it.optString("name").endsWith(".hap") }
                if (asset == null) {
                    AppLog.log("${rel.optString("tag_name")} sürümünde .hap dosyası yok.")
                    return@thread
                }
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStorageDirectory(), "haps")
                val out = Updater.downloadAsset(asset.optLong("id"), File(dir, FILE_NAME))
                val head = out.inputStream().use { val b = ByteArray(2); it.read(b); String(b) }
                if (head != "PK") {
                    out.delete()
                    AppLog.log("İnen dosya saat paketi değil, silindi.")
                    return@thread
                }
                AppLog.log(
                    "Saat uygulaması indirildi (${rel.optString("tag_name")}, ${out.length() / 1024} KB): " +
                        "haps/$FILE_NAME. DevEco Assistant -> Apps -> Install."
                )
            } catch (e: Exception) {
                AppLog.log("Saat uygulaması indirilemedi: ${e.message}")
            }
        }
    }

    private fun canWriteSdcard(activity: Activity): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun requestWrite(activity: Activity) {
        AppLog.log("Önce 'tüm dosyalara erişim' iznini ver (haps klasörüne yazmak için), sonra tekrar bas.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${activity.packageName}")
            )
            try {
                activity.startActivity(intent)
            } catch (e: Exception) {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            activity.requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 77)
        }
    }
}
