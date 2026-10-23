package com.emir.watchbttest.tools

import android.app.KeyguardManager
import android.app.SearchManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.emir.watchbttest.AppLog
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * YouTube Music'te şarkı çalar. Görüşme sırasında müzik çalınamayacağı için
 * istek bekletilir; görüşme kapanınca (telefon kilitliyse kilit açılınca) başlar.
 */
class MusicTool(private val context: Context) : AssistantTool {

    override val name = "play_music"
    override val description =
        "Kullanıcının telefonunda YouTube Music'te şarkı, sanatçı veya çalma listesi çalar. " +
            "Görüşme kapandıktan hemen sonra başlar."
    override val inputSchema = objectSchema(
        "query" to stringProp("Aranacak şarkı/sanatçı, ör. 'Tarkan Kuzu Kuzu'"),
        required = listOf("query")
    )

    /** Görüşme bitince çalınacak istek. */
    @Volatile
    var pending: String? = null
        private set

    private val main = Handler(Looper.getMainLooper())

    override fun run(input: JSONObject): String {
        val q = input.optString("query").trim()
        if (q.isEmpty()) return "Ne çalınacağı belirtilmedi."
        pending = q
        return if (isLocked())
            "Telefon kilitli: '$q' kullanıcı telefonun kilidini açtığı anda YouTube Music'te başlayacak. Bunu kısaca söyle; görüşme şimdi kapanacak."
        else
            "Tamam: '$q' görüşme kapanınca YouTube Music'te başlayacak. Bunu kısaca söyle; görüşme şimdi kapanacak."
    }

    /** Bekleyen şarkı varsa çalar. Görüşme kapandıktan sonra çağrılır. */
    fun playPending() {
        val q = pending ?: return
        pending = null
        if (!isLocked()) {
            playNow(q)
            return
        }
        AppLog.log("Telefon kilitli; kilit açılınca çalınacak: $q")
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                try { context.unregisterReceiver(this) } catch (_: Exception) {}
                playNow(q)
            }
        }
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
    }

    fun clearPending() {
        pending = null
    }

    private fun isLocked(): Boolean =
        (context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    /** YouTube'da şarkının videosunu bulur ve YouTube Music'te doğrudan açar (otomatik başlar). */
    private fun playNow(q: String) {
        AppLog.log("Müzik aranıyor: $q")
        thread {
            val id = try {
                findVideoId(q)
            } catch (e: Exception) {
                AppLog.log("Video bulunamadı: ${e.message}"); null
            }
            main.post {
                try {
                    if (id != null) {
                        val uri = Uri.parse("https://music.youtube.com/watch?v=$id")
                        AppLog.log("Çalınıyor: $uri")
                        try {
                            start(Intent(Intent.ACTION_VIEW, uri).setPackage(YT_MUSIC))
                        } catch (e: Exception) {
                            start(Intent(Intent.ACTION_VIEW, uri)) // YouTube Music yoksa tarayıcı
                        }
                    } else {
                        start(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                            putExtra(SearchManager.QUERY, q)
                            setPackage(YT_MUSIC)
                        })
                    }
                } catch (e: Exception) {
                    AppLog.log("Müzik açılamadı: ${e.message}")
                }
            }
        }
    }

    private fun start(i: Intent) {
        context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** YouTube arama sayfasından ilk videonun kimliğini çeker (anahtar gerekmez). */
    private fun findVideoId(q: String): String? {
        val html = httpGet(
            "https://www.youtube.com/results?search_query=${urlEncode(q)}",
            mapOf(
                "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Safari/537.36",
                "Accept-Language" to "tr-TR,tr;q=0.9"
            )
        )
        return Regex("\"videoId\":\"([A-Za-z0-9_-]{11})\"").find(html)?.groupValues?.get(1)
    }

    companion object {
        private const val YT_MUSIC = "com.google.android.apps.youtube.music"
    }
}
