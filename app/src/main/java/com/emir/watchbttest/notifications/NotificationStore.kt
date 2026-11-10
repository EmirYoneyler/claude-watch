package com.emir.watchbttest.notifications

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Bildirim geçmişi: filesDir'de, yalnızca son 48 saati tutan küçük bir JSON dosyası.
 * Veri telefondan çıkmaz; Claude'a sadece istenen aralığın kısaltılmış özeti gider.
 */
object NotificationStore {

    const val RETENTION_MS = 48L * 60 * 60 * 1000
    private const val MAX_ITEMS = 500
    private const val MAX_TEXT = 300

    /** Seçilebilecek uygulamalar (paket adı -> görünen ad). Listeyi genişletmek için buraya ekle. */
    val KNOWN_APPS = linkedMapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp Business",
        "org.telegram.messenger" to "Telegram",
        "com.google.android.gm" to "Gmail",
        "trendyol.com" to "Trendyol"
    )

    /** Hiç seçim yapılmadıysa yalnızca WhatsApp açık (dar başla). */
    val DEFAULT_ALLOWED = setOf("com.whatsapp", "com.whatsapp.w4b")

    private const val PREFS = "notification_history"
    private const val KEY_ALLOWED = "allowed_packages"

    // Doğrulama kodu, şifre ve banka/ödeme bildirimleri hiç kaydedilmez
    private val SENSITIVE = Regex(
        "doğrulama|dogrulama|onay kodu|giriş kodu|tek kullanımlık|şifre|sifre|parola|otp|" +
            "verification|one[- ]time|passcode|security code|\\bcode\\b|\\bpin\\b|\\bcvv\\b|3d secure|3d güvenli|" +
            "\\b\\d{4,8}\\b.*(kodu|code)|(kodu|code).*\\b\\d{4,8}\\b|" +
            "banka|bank\\b|iban|\\beft\\b|havale|bakiye|hesabınız|hesabiniz|kartınız|kartiniz|kart limit|" +
            "harcama|ödeme|odeme|\\bpayment\\b|\\bbalance\\b|\\btransaction\\b|[\\d.,]+\\s?(tl|₺|try)\\b",
        RegexOption.IGNORE_CASE
    )

    class Item(val pkg: String, val app: String, val title: String, val text: String, val time: Long)

    private lateinit var file: File
    private var prefs: SharedPreferences? = null
    @Volatile private var allowed: Set<String> = DEFAULT_ALLOWED
    private val items = mutableListOf<Item>()

    @Synchronized
    fun init(context: Context) {
        if (::file.isInitialized) return
        file = File(context.applicationContext.filesDir, "notifications.json")
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        allowed = prefs?.getStringSet(KEY_ALLOWED, null)?.toSet() ?: DEFAULT_ALLOWED
        try {
            if (file.exists()) {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    items += Item(o.optString("pkg"), o.optString("app"), o.optString("title"), o.optString("text"), o.optLong("time"))
                }
            }
        } catch (e: Exception) {
            items.clear()
        }
        prune()
    }

    fun isAllowed(pkg: String) = pkg in allowed && pkg in KNOWN_APPS

    fun allowedPackages(): Set<String> = allowed

    /** İzin listesini kaydeder; listede olmayan uygulamaların eski kayıtları da silinir. */
    @Synchronized
    fun setAllowed(pkgs: Set<String>) {
        allowed = pkgs.filter { it in KNOWN_APPS }.toSet()
        prefs?.edit()?.putStringSet(KEY_ALLOWED, allowed)?.apply()
        if (::file.isInitialized) {
            items.removeAll { it.pkg !in allowed }
            save()
        }
    }

    /** Doğrulama kodu / şifre içeren metinler hiç kaydedilmez. */
    fun isSensitive(vararg parts: String?): Boolean = SENSITIVE.containsMatchIn(parts.filterNotNull().joinToString(" "))

    /** @return true: kaydedildi. */
    @Synchronized
    fun add(pkg: String, title: String, text: String, time: Long): Boolean {
        if (!::file.isInitialized || !isAllowed(pkg)) return false
        if (text.isBlank() || isSensitive(title, text)) return false
        // WhatsApp aynı bildirimi güncelleyerek tekrar gönderebilir
        if (items.any { it.pkg == pkg && it.title == title && it.text == text && Math.abs(it.time - time) < 2000 }) return false
        items += Item(pkg, KNOWN_APPS[pkg] ?: pkg, title.take(80), text.take(MAX_TEXT), time)
        prune()
        save()
        return true
    }

    /** Son [hours] saatin kayıtları, yeniden eskiye. */
    @Synchronized
    fun recent(hours: Int): List<Item> {
        val since = System.currentTimeMillis() - hours.coerceIn(1, 48) * 3_600_000L
        return items.filter { it.time >= since }.sortedByDescending { it.time }
    }

    @Synchronized
    fun clear() {
        items.clear()
        if (::file.isInitialized) file.delete()
    }

    private fun prune() {
        val cutoff = System.currentTimeMillis() - RETENTION_MS
        items.removeAll { it.time < cutoff }
        while (items.size > MAX_ITEMS) items.removeAt(0)
    }

    private fun save() {
        try {
            val arr = JSONArray()
            items.forEach {
                arr.put(JSONObject().put("pkg", it.pkg).put("app", it.app).put("title", it.title).put("text", it.text).put("time", it.time))
            }
            file.writeText(arr.toString())
        } catch (e: Exception) {
            // Kayıt başarısızsa bellekteki liste yine de çalışır
        }
    }
}
