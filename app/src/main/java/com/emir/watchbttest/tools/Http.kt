package com.emir.watchbttest.tools

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Basit GET isteği (araçlar için). */
internal fun httpGet(
    url: String,
    headers: Map<String, String> = emptyMap(),
    followRedirects: Boolean = true,
    maxChars: Int = Int.MAX_VALUE
): String {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 15_000
        instanceFollowRedirects = followRedirects
        headers.forEach { (k, v) -> setRequestProperty(k, v) }
    }
    try {
        val code = conn.responseCode
        if (!followRedirects && code in 300..399) throw RedirectException(conn.getHeaderField("Location").orEmpty())
        if (code !in 200..299) throw RuntimeException("HTTP $code")
        return conn.inputStream.bufferedReader().use { r ->
            if (maxChars == Int.MAX_VALUE) r.readText()
            else {
                val sb = StringBuilder()
                val buf = CharArray(4096)
                while (sb.length < maxChars) {
                    val n = r.read(buf, 0, minOf(buf.size, maxChars - sb.length))
                    if (n < 0) break
                    sb.append(buf, 0, n)
                }
                sb.toString()
            }
        }
    } finally {
        conn.disconnect()
    }
}

internal fun urlEncode(s: String): String = URLEncoder.encode(s, "UTF-8")

/** [httpGet] yönlendirmeyi kendisi izlemediğinde, gidilmek istenen adresi taşır. */
internal class RedirectException(val location: String) : RuntimeException("Yönlendirme: $location")
