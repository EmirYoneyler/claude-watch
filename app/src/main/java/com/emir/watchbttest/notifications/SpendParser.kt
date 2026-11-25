package com.emir.watchbttest.notifications

import java.util.Locale

/**
 * Banka/kart uygulaması bildiriminden harcamayı (tutar, işyeri, kategori) ayıklar. Android'e bağlı değil.
 * Ham bildirim metni burada işlenir ve atılır; yalnızca [Spend] (tutar, işyeri, kategori, zaman) kalır.
 *
 * KONTROL ET: Bildirim kalıpları ve paket adları gerçek bildirimlerden doğrulanmadı; yaygın Türkçe
 * kalıplara göre yazıldı. Emir'in bankalarında tutar/işyeri yanlış çıkıyorsa [MERCHANT_PATTERNS] ve
 * [BANK_PACKAGES] buna göre düzeltilmeli.
 */
object SpendParser {

    /** Tutar kuruş olarak (Long): kayan nokta hatası olmasın. */
    data class Spend(val kurus: Long, val merchant: String, val category: String, val time: Long, val bank: String)

    /** KONTROL ET: paket adları tahmindir; Emir'in kendi 2-3 bankasına göre düzenlenecek. */
    val BANK_PACKAGES = linkedMapOf(
        "com.garanti.cepsubesi" to "Garanti BBVA",
        "com.pozitron.iscep" to "İş Bankası",
        "com.akbank.android.apps.akbank_direkt" to "Akbank",
        "com.ykb.android" to "Yapı Kredi",
        "finansbank.enpara" to "Enpara"
    )

    fun isBankPackage(pkg: String) = pkg in BANK_PACKAGES

    // Harcama (gider) belirten kelimeler / gelir ya da bilgi belirten kelimeler
    private val SPEND_WORDS = Regex("harcama|çekildi|cekildi|alışveriş|alisveris|ödeme yapıldı|odeme yapildi|provizyon|işlem yapıldı", RegexOption.IGNORE_CASE)
    private val NOT_SPEND_WORDS = Regex(
        "iade|yatırıldı|yatirildi|hesabınıza geçti|hesabiniza gecti|gelen havale|gelen eft|maaş|maas|bakiye|limit|ekstre|son ödeme|asgari",
        RegexOption.IGNORE_CASE
    )

    // 1.234,56 · 245,90 · 245 · 245.90 ; önünde ya da arkasında TL / ₺ / TRY
    private const val NUM = "\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?"
    private val AMOUNT = Regex("(?:₺|\\bTRY\\b|\\bTL\\b)\\s*($NUM)(?!\\d)|(?<![\\d.,])($NUM)\\s*(?:₺|TRY\\b|TL\\b)", RegexOption.IGNORE_CASE)

    /** KONTROL ET: işyeri kalıpları; ilk eşleşen kazanır. */
    private val MERCHANT_PATTERNS = listOf(
        Regex("([^.\\n]{2,40}?)\\s+(?:işyerinde|isyerinde|işyerinden|isyerinden)", RegexOption.IGNORE_CASE),
        Regex("(?:tarihinde|saatinde)\\s+([^.\\n]{2,40}?)\\s+(?:'?(?:de|da|te|ta)\\b|için)", RegexOption.IGNORE_CASE),
        Regex("([A-ZÇĞİÖŞÜ0-9][A-ZÇĞİÖŞÜ0-9 *&.\\-]{2,38}?)\\s*(?:'(?:de|da|te|ta)\\b)"),
        Regex("(?:yerinde|mağazasında|magazasinda)\\s*:?\\s*([^.\\n]{2,40})", RegexOption.IGNORE_CASE)
    )

    /** İlk sürüm için elle sözlük (küçük harf, Türkçe). Tanınmayan: "diğer". */
    private val CATEGORIES = linkedMapOf(
        "abonelik" to listOf("netflix", "spotify", "youtube", "disney", "amazon prime", "exxen", "blutv", "icloud", "apple.com/bill", "google one", "chatgpt", "openai", "gain"),
        "yemek" to listOf("yemeksepeti", "getir", "trendyol yemek", "migros yemek", "starbucks", "burger", "kebap", "restoran", "restaurant", "cafe", "kafe", "pizza", "döner", "doner", "lokanta", "pastane", "fırın", "firin", "simit", "mcdonald", "kfc", "dominos", "popeyes", "market", "bim", "a101", "şok", "sok market", "migros", "carrefour"),
        "ulaşım" to listOf("uber", "bitaksi", "iett", "istanbulkart", "metro", "otobüs", "otobus", "petrol", "opet", "shell", "bp ", "total", "akaryakıt", "akaryakit", "taksi", "marmaray", "thy", "pegasus", "otopark", "hgs", "ogs")
    )

    /** Karşılaştırma için: büyük/küçük harf ve Türkçe i/ı farkı yok sayılır ("MIGROS" = "migros"). */
    fun norm(s: String): String = s.replace('İ', 'i').lowercase(Locale.ROOT).replace('ı', 'i')

    fun categoryOf(merchant: String): String {
        val m = norm(merchant)
        // Netflix gibi abonelikler "market" gibi geniş sözcüklerden önce kontrol edilir (sıra: abonelik, yemek, ulaşım)
        for ((cat, keys) in CATEGORIES) if (keys.any { m.contains(norm(it)) }) return cat
        return "diğer"
    }

    /** "1.234,56" → 123456 kuruş. Biçim anlaşılmazsa null. */
    fun parseAmountKurus(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val normalized = when {
            s.contains(',') -> s.replace(".", "").replace(',', '.')          // 1.234,56 / 245,9
            Regex("^\\d{1,3}(\\.\\d{3})+$").matches(s) -> s.replace(".", "") // 1.234 (binlik)
            else -> s                                                         // 245 / 245.90
        }
        val parts = normalized.split('.')
        if (parts.size > 2 || parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
        val lira = parts[0].toLongOrNull() ?: return null
        val frac = parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLongOrNull() ?: 0L
        return lira * 100 + frac
    }

    /** Bildirimden harcama çıkar; harcama değilse (gelir, bakiye, kod, tutarsız) null. */
    fun parse(pkg: String, title: String, text: String, time: Long): Spend? {
        val bank = BANK_PACKAGES[pkg] ?: return null
        val all = "$title\n$text"
        if (!SPEND_WORDS.containsMatchIn(all)) return null
        if (NOT_SPEND_WORDS.containsMatchIn(all)) return null
        val m = AMOUNT.find(all) ?: return null
        val kurus = parseAmountKurus(m.groups[1]?.value ?: m.groups[2]?.value ?: return null) ?: return null
        if (kurus <= 0L) return null
        val merchant = merchantOf(all)
        return Spend(kurus, merchant, categoryOf(merchant), time, bank)
    }

    // "Kartınızdan tutarında harcama MIGROS" -> "MIGROS": işyeri adından önceki dolgu sözcükleri atılır
    private val FILLER = Regex("^.*\\b(?:harcama|harcaması|tutarında|tutarinda|yapıldı|yapildi|kartınızdan|kartinizdan|kartınızla|kartinizla|kartınız|kartiniz)\\s+", RegexOption.IGNORE_CASE)

    internal fun merchantOf(text: String): String {
        // Tutarı çıkar ki "245,90 TL" işyeri sanılmasın
        val clean = AMOUNT.replace(text, " ")
        for (p in MERCHANT_PATTERNS) {
            val g = p.find(clean)?.groups?.get(1)?.value ?: continue
            val name = g.replace(FILLER, "").trim().trim('\'', ':', '-', ',').replace(Regex("\\s+"), " ")
            if (name.length >= 2 && !name.contains("kart", ignoreCase = true) && name.none { it == '\n' }) return name.take(40)
        }
        return "bilinmeyen işyeri"
    }

    /** 123456 → "1.234,56" (kuruş 0 ise "1.234"). */
    fun formatTl(kurus: Long): String {
        val lira = kurus / 100
        val k = (kurus % 100).toInt()
        val l = lira.toString().reversed().chunked(3).joinToString(".").reversed()
        return if (k == 0) l else "$l,${k.toString().padStart(2, '0')}"
    }
}
