package com.emir.watchbttest.hands

import com.emir.watchbttest.tools.RedirectException
import com.emir.watchbttest.tools.httpGet
import java.net.InetAddress
import java.net.URI

/**
 * Elin adres isteği: tools/Http.kt üzerinden, ama yönlendirmeler tek tek izlenir ve her adım izinli alan adlarına karşı
 * yeniden denetlenir; yerel/özel ağ adreslerine (127.x, 10.x, 192.168.x ...) gidilmez; yanıt [MAX_CHARS] ile kısılır.
 */
object HandHttp {
    const val MAX_CHARS = 200_000
    private const val MAX_REDIRECTS = 3

    fun get(url: String, domains: List<String>): String {
        var cur = url
        repeat(MAX_REDIRECTS + 1) {
            val uri = URI(cur)
            val host = uri.host ?: throw RuntimeException("geçersiz adres")
            if (!HandStore.hostAllowed(host, domains)) throw RuntimeException("izinsiz alan adı: $host")
            if (isLocal(host)) throw RuntimeException("yerel ağ adresi")
            try {
                return httpGet(cur, mapOf("User-Agent" to "Mozilla/5.0 (Jarvis el)"), followRedirects = false, maxChars = MAX_CHARS)
            } catch (e: RedirectException) {
                cur = uri.resolve(e.location).toString()
            }
        }
        throw RuntimeException("çok fazla yönlendirme")
    }

    private fun isLocal(host: String): Boolean = try {
        InetAddress.getAllByName(host).any { it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress || it.isAnyLocalAddress }
    } catch (e: Exception) { true }
}
