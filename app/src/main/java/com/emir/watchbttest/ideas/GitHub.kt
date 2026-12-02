package com.emir.watchbttest.ideas

import com.emir.watchbttest.BuildConfig
import java.net.HttpURLConnection
import java.net.URL

/** GitHub REST API için küçük yardımcı (telefondaki GITHUB_TOKEN ile). Arka planda çağrılır. */
object GitHub {

    class Response(val code: Int, val body: String) {
        val ok get() = code in 200..299
    }

    /** [path] "/repos/..." gibi API yolu. [raw] true ise dosya içeriği ham olarak istenir. */
    fun request(method: String, path: String, json: String? = null, raw: Boolean = false): Response {
        val conn = (URL("https://api.github.com$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("Authorization", "Bearer ${BuildConfig.GITHUB_TOKEN}")
            setRequestProperty("Accept", if (raw) "application/vnd.github.raw+json" else "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (json != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (json != null) conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return Response(code, body)
        } finally {
            conn.disconnect()
        }
    }

    /** Repodaki bir dosyayı ham bayt olarak indirir (ör. ekran görüntüsü); olmazsa null. [path] "/repos/..." API yolu. */
    fun requestBytes(path: String, maxBytes: Int = 4_000_000): ByteArray? {
        val conn = (URL("https://api.github.com$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer ${BuildConfig.GITHUB_TOKEN}")
            setRequestProperty("Accept", "application/vnd.github.raw+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            return if (bytes.size > maxBytes) null else bytes
        } finally {
            conn.disconnect()
        }
    }
}
