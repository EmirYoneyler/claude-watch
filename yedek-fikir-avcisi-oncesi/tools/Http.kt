package com.emir.watchbttest.tools

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Basit GET isteği (araçlar için). */
internal fun httpGet(url: String, headers: Map<String, String> = emptyMap()): String {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 15_000
        headers.forEach { (k, v) -> setRequestProperty(k, v) }
    }
    try {
        val code = conn.responseCode
        if (code !in 200..299) throw RuntimeException("HTTP $code")
        return conn.inputStream.bufferedReader().use { it.readText() }
    } finally {
        conn.disconnect()
    }
}

internal fun urlEncode(s: String): String = URLEncoder.encode(s, "UTF-8")
