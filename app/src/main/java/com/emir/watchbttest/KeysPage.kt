package com.emir.watchbttest

import android.text.InputType
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import com.emir.watchbttest.events.EventGate
import com.emir.watchbttest.ui.Page
import com.emir.watchbttest.ui.Palette
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Anahtarlar: Claude, GitHub ve olay kapısı anahtarlarının girildiği, denendiği ve silindiği sayfa (bkz. [Keys]). */
class KeysPage : Page() {

    override val pageTitle = "Anahtarlar"

    /** Son "Dene" sonuçları (sayfa açık kaldıkça). */
    private val results = mutableMapOf<Keys.Key, Pair<String, Boolean>>()

    override fun onResume() {
        super.onResume()
        rerender()
    }

    override fun render() {
        setSubtitle("Yalnızca bu telefonda saklanır · yedeğe girmez")

        keyCard(
            Keys.Key.CLAUDE, "Claude anahtarı",
            "Jarvis'in konuşması için gerekli. Claude Console → API Keys sayfasından alınır, \"sk-ant-\" ile başlar.",
            "https://console.anthropic.com/settings/keys", ::checkClaude
        )
        keyCard(
            Keys.Key.GITHUB, "GitHub anahtarı",
            "Fikir kutusu, devredilen işler, staj ilanları ve PR'lar için. Bilgisayarındaki local.properties dosyasının " +
                "GITHUB_TOKEN satırını olduğu gibi yapıştırabilirsin.",
            "https://github.com/settings/personal-access-tokens", ::checkGitHub
        )

        section("Olay kapısı", "İsteğe bağlı · servisler Jarvis'e haber versin diye")
        field(Keys.Key.EVENT_TOPIC, "Konu adı", "Uzun ve tahmin edilemez olmalı.")
        field(Keys.Key.EVENT_SECRET, "Gizli anahtar", "Olayların imzası bununla doğrulanır; gönderen servisle aynı olmalı.")
        field(Keys.Key.EVENT_SERVER, "Sunucu", "Boşsa https://ntfy.sh kullanılır.")
    }

    private fun keyCard(key: Keys.Key, title: String, about: String, url: String, check: (String) -> Pair<String, Boolean>) {
        val value = Keys.get(key)
        val c = card(stroke = if (value.isBlank()) Palette.ACCENT else null)
        c.heading(title)
        c.body(about)
        if (value.isBlank()) {
            c.meta("Girilmedi", Palette.WARN)
            actions(c, "Anahtar gir" to { ask(key, title) }, "Anahtar al" to { openUrl(url) })
            return
        }
        c.meta("Kayıtlı: …${value.takeLast(4)}")
        results[key]?.let { (text, ok) -> c.meta(text, if (ok) Palette.OK else Palette.WARN) }
        actions(c,
            "Dene" to { tryKey(key, check) },
            "Değiştir" to { ask(key, title) },
            "Sil" to { remove(key, title) })
    }

    private fun field(key: Keys.Key, title: String, about: String) {
        val value = Keys.get(key)
        val c = card()
        c.heading(title)
        c.body(about)
        if (value.isBlank()) {
            actions(c, "Gir" to { ask(key, title) })
        } else {
            c.meta(if (key == Keys.Key.EVENT_SERVER) value else "Kayıtlı: …${value.takeLast(4)}")
            actions(c, "Değiştir" to { ask(key, title) }, "Sil" to { remove(key, title) })
        }
    }

    private fun ask(key: Keys.Key, title: String) {
        val input = EditText(this).apply {
            hint = "Yapıştır"
            inputType = InputType.TYPE_CLASS_TEXT or
                if (key == Keys.Key.EVENT_SERVER) InputType.TYPE_TEXT_VARIATION_URI else InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("Kaydet") { _, _ -> if (input.text.isNotBlank()) save(key, input.text.toString()) }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun remove(key: Keys.Key, title: String) =
        confirm("Silinsin mi?", "$title bu telefondan silinir.", "Sil") { save(key, "") }

    private fun save(key: Keys.Key, value: String) {
        Keys.set(key, value)
        results.remove(key)
        if (key.name.startsWith("EVENT_")) {
            EventGate.stop()
            EventGate.start(this)
        }
        rerender()
    }

    private fun tryKey(key: Keys.Key, check: (String) -> Pair<String, Boolean>) {
        toast("Deneniyor…")
        val value = Keys.get(key)
        thread(name = "key-check") {
            val r = try {
                check(value)
            } catch (e: Exception) {
                "Denenemedi: ${e.message}" to false
            }
            main.post {
                if (isDestroyed || Keys.get(key) != value) return@post
                results[key] = r
                rerender()
            }
        }
    }

    private fun checkClaude(value: String): Pair<String, Boolean> {
        val conn = open("https://api.anthropic.com/v1/models")
        conn.setRequestProperty("x-api-key", value)
        conn.setRequestProperty("anthropic-version", "2023-06-01")
        return conn.result { "Çalışıyor ✓" }
    }

    private fun checkGitHub(value: String): Pair<String, Boolean> {
        val conn = open("https://api.github.com/user")
        conn.setRequestProperty("Authorization", "Bearer $value")
        return conn.result {
            val until = conn.getHeaderField("github-authentication-token-expiration")
            if (until.isNullOrBlank()) "Çalışıyor ✓ · süresiz" else "Çalışıyor ✓ · bitiş: ${until.take(10)}"
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 20_000
    }

    private fun HttpURLConnection.result(okText: () -> String): Pair<String, Boolean> = try {
        when (val code = responseCode) {
            in 200..299 -> okText() to true
            401, 403 -> "Anahtar geçersiz ($code)" to false
            else -> "Şu an denenemedi ($code)" to false
        }
    } finally {
        disconnect()
    }
}
