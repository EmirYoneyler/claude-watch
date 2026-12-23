package com.emir.watchbttest

import android.content.Context
import android.content.SharedPreferences
import java.net.HttpURLConnection

/**
 * Gizli anahtarlar. Repo ve yayınlanan APK herkese açık olduğu için hiçbiri kodda ya da derlemede bulunmaz:
 * [KeysPage] sayfasından bir kez girilir, yalnızca bu telefonda saklanır, yedeğe girmez (res/xml/backup_rules.xml).
 */
object Keys {

    enum class Key(val pref: String) {
        CLAUDE("anthropic"),
        GITHUB("github"),
        EVENT_SERVER("event_server"),
        EVENT_TOPIC("event_topic"),
        EVENT_SECRET("event_secret")
    }

    /** Dosya adı yedek kurallarında da geçer; değiştirirsen orayı da güncelle. */
    private const val PREFS = "claude_keys"

    @Volatile
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    val claude: String get() = get(Key.CLAUDE)
    val github: String get() = get(Key.GITHUB)

    fun get(key: Key): String = prefs?.getString(key.pref, "").orEmpty()

    fun set(key: Key, raw: String) {
        prefs?.edit()?.putString(key.pref, clean(raw))?.apply()
    }

    /** Yapıştırırken gelen boşluk, satır sonu, tırnak ve "ANTHROPIC_API_KEY=" gibi önekleri temizler. */
    fun clean(raw: String): String =
        raw.replace(Regex("[\\s\"']"), "").replace(Regex("^[A-Z][A-Z_]*="), "")
}

/** GitHub yetki başlığı. Anahtar girilmemişse eklenmez: herkese açık repodan güncelleme anahtarsız da çalışır. */
fun HttpURLConnection.authorizeGitHub() {
    Keys.github.takeIf { it.isNotBlank() }?.let { setRequestProperty("Authorization", "Bearer $it") }
}
