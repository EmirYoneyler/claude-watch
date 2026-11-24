package com.emir.watchbttest.tools

import android.content.Context
import android.content.SharedPreferences
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.TimeUnit

/**
 * Gmail'e salt-okunur erişim (yalnızca gmail.readonly). Google Identity Services AuthorizationClient kullanır.
 *
 * İzin bir kez "Posta" sayfasından (ekran açılarak) verilir. Sonra jeton arka planda sessizce yenilenir:
 * `authorize()` izin zaten verilmişse ekransız jeton döndürür. Jeton yaklaşık 1 saat geçerlidir; yalnızca
 * bellekte tutulur, diske yazılmaz. Diske sadece "bağlı" işareti yazılır.
 */
object MailAuth {

    const val SCOPE = "https://www.googleapis.com/auth/gmail.readonly"
    private const val TOKEN_LIFETIME_MS = 50 * 60_000L

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    @Volatile private var token: String? = null
    @Volatile private var tokenAt = 0L

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        prefs = app.getSharedPreferences("mail_auth", Context.MODE_PRIVATE)
    }

    /** Emir izni bir kez verdi mi (sayfada "bağlandı" işareti). */
    val isConnected: Boolean get() = ::app.isInitialized && prefs.getBoolean("connected", false)

    fun request(): AuthorizationRequest =
        AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    /** Sayfadaki izin ekranından dönen sonucu işler; jetonu döndürür (yoksa null). */
    fun onResult(result: AuthorizationResult): String? {
        val t = result.accessToken
        if (t != null) {
            token = t; tokenAt = System.currentTimeMillis()
            prefs.edit().putBoolean("connected", true).apply()
        }
        return t
    }

    /** Bağlantıyı bu telefonda kapatır (Google tarafındaki izni Emir hesap sayfasından kaldırır). */
    fun disconnect() {
        token = null; tokenAt = 0
        if (::app.isInitialized) prefs.edit().putBoolean("connected", false).apply()
    }

    /** Geçerli jeton; arka plan iş parçacığında çağrılır (bekler). Alamazsa [MailException] atar. */
    fun accessToken(): String {
        if (!::app.isInitialized) throw MailException("Posta henüz hazır değil.")
        val cached = token
        if (cached != null && System.currentTimeMillis() - tokenAt < TOKEN_LIFETIME_MS) return cached
        if (!isConnected) throw MailException(NOT_CONNECTED)
        val res = try {
            Tasks.await(Identity.getAuthorizationClient(app).authorize(request()), 20, TimeUnit.SECONDS)
        } catch (e: Exception) {
            throw MailException("Posta jetonu alınamadı: ${e.message}")
        }
        // Ekran gerekiyorsa (izin geri alınmış) arka planda açılamaz
        if (res.hasResolution() || res.accessToken == null) {
            disconnect()
            throw MailException("Posta izni yenilenmeli; ana ekran → Posta sayfasından yeniden bağla.")
        }
        return onResult(res)!!
    }

    /** Jeton Gmail'e reddedildiyse (401) önbelleği at. */
    fun invalidate() { token = null; tokenAt = 0 }

    const val NOT_CONNECTED = "Posta bağlı değil. Ana ekran → Posta sayfasından Google izni verilmeli."
}

class MailException(message: String) : RuntimeException(message)
