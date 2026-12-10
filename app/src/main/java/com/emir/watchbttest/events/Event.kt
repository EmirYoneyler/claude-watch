package com.emir.watchbttest.events

import org.json.JSONObject
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Olay kapısına gelen tek bir olay. Gönderen (staj-radari, laptop-runner, APK derlemesi...) kısa bir JSON yollar:
 * `{"id","ts","source","type","text","score"?,"dedup"?,"sig"}`. Biçim ve imza hesabı docs/olay-kapisi/README.md'de.
 *
 * [text] DIŞ KAYNAKTIR: istem enjeksiyonu taşıyabilir; yalnızca veri olarak gösterilir, hiçbir zaman talimat sayılmaz.
 */
class Event(
    val id: String,
    /** Gönderenin saati (ms, epoch). İmzaya girer; eski/gelecek tarihli olaylar reddedilir. */
    val ts: Long,
    val source: String,
    val type: String,
    val text: String,
    /** İsteğe bağlı puan (ör. staj uyumu 0-10); yoksa null. */
    val score: Double? = null,
    /** İsteğe bağlı tekrar anahtarı: aynı anahtar günde bir kez bildirilir. Yoksa kaynak+tür+metinden türetilir. */
    val dedup: String = ""
) {
    /** Aynı olayın (farklı kimlikle de olsa) ikinci kez bildirilmemesi için anahtar. */
    fun dedupKey(): String = (dedup.ifBlank { "$source|$type|${text.trim().lowercase()}" }).let { "$source|" + it.take(300) }
}

object EventAuth {

    private const val MAC = "HmacSHA256"

    /** İmzalanan metin: alanlar sırayla, satır sonuyla ayrılır (JSON biçimine bağlı değil). */
    fun canonical(id: String, ts: Long, source: String, type: String, score: String, dedup: String, text: String): String =
        listOf(id, ts.toString(), source, type, score, dedup, text).joinToString("\n")

    fun scoreText(score: Double?): String = score?.let { if (it == Math.floor(it) && !it.isInfinite()) it.toLong().toString() else it.toString() } ?: ""

    fun sign(secret: String, canonical: String): String {
        val mac = Mac.getInstance(MAC)
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), MAC))
        return mac.doFinal(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /** Sabit zamanlı karşılaştırma ile imza doğrulama. Anahtar boşsa HİÇBİR ŞEY doğrulanmaz. */
    fun verify(secret: String, canonical: String, sig: String): Boolean {
        if (secret.isBlank() || sig.isBlank()) return false
        val expected = sign(secret, canonical).toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(expected, sig.trim().lowercase().toByteArray(Charsets.UTF_8))
    }

    sealed class Parsed {
        class Ok(val event: Event) : Parsed()
        class Rejected(val reason: String) : Parsed()
    }

    /**
     * Ham ileti → doğrulanmış olay. İmza doğrulanmadan ya da süresi geçmişse olay verilmez ([Parsed.Rejected]).
     * Alanlar kısaltılır; kimlik ve kaynak güvenli karakterlerle sınırlanır.
     */
    fun parse(raw: String, secret: String, now: Long, maxAgeMs: Long, maxFutureMs: Long): Parsed {
        val o = try { JSONObject(raw) } catch (e: Exception) { return Parsed.Rejected("JSON değil") }
        val id = o.optString("id")
        val source = o.optString("source")
        val type = o.optString("type")
        val text = o.optString("text")
        val dedup = o.optString("dedup")
        val ts = o.optLong("ts", 0)
        if (id.isBlank() || source.isBlank() || type.isBlank() || ts <= 0) return Parsed.Rejected("eksik alan")
        val score = if (o.has("score") && !o.isNull("score")) o.optDouble("score", Double.NaN).takeIf { !it.isNaN() } else null
        // İmza, alınan alanların AYNEN kendisi üzerinden doğrulanır (kısaltma/temizlik imzadan sonra yapılır)
        val canon = canonical(id, ts, source, type, scoreText(score), dedup, text)
        if (!verify(secret, canon, o.optString("sig"))) return Parsed.Rejected("imza geçersiz")
        if (now - ts > maxAgeMs) return Parsed.Rejected("çok eski")
        if (ts - now > maxFutureMs) return Parsed.Rejected("gelecek tarihli")
        val safeId = id.take(80)
        val safeSource = source.lowercase().replace(Regex("[^a-z0-9_.-]"), "").take(40)
        val safeType = type.lowercase().replace(Regex("[^a-z0-9_.-]"), "").take(40)
        if (safeSource.isEmpty() || safeType.isEmpty()) return Parsed.Rejected("kaynak/tür geçersiz")
        return Parsed.Ok(Event(safeId, ts, safeSource, safeType, clean(text, 500), score, dedup.take(200)))
    }

    /** Dış metni tek satıra indirir, kontrol/yön karakterlerini ve çerçeve taklidi işaretlerini atar. */
    fun clean(s: String, max: Int): String = s
        .replace("<<", "‹‹").replace(">>", "››")
        .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u200B-\\u200F\\u202A-\\u202E\\u2060\\uFEFF]"), "")
        .replace(Regex("\\s+"), " ").trim().take(max)
}
