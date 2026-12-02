package com.emir.watchbttest

/** Uygulamanın tüm ayarları tek yerde. */
object Config {

    // ---- Claude ----
    /** Varsayılan hızlı ve ucuz model: her görüşme bununla başlar. */
    const val MODEL_FAST = "claude-haiku-5-5"
    /** Büyük model: görüşmenin başında "derin düşün" / "acele etme" denirse o görüşme boyunca kullanılır. */
    const val MODEL_DEEP = "claude-sonnet-5-5"
    /**
     * API bir üst sınır istiyor; pratikte sınırsız olacak kadar yüksek tutuldu.
     * Cevabın uzunluğunu sistem mesajı belirler. Kullanılmayan kısım ücretlendirilmez.
     */
    const val MAX_TOKENS = 16000

    /** Bir modelin fiyatı (dolar / 1 milyon token). */
    class Price(val input: Double, val output: Double, val cacheWrite: Double, val cacheRead: Double)

    private val PRICE_HAIKU = Price(0.10, 0.50, 0.125, 0.01)
    private val PRICE_SONNET = Price(2.00, 10.00, 2.50, 0.10)

    /**
     * Kullanım ekranı için model başına fiyatlar (100 bin token altı istemler, 5 dakikalık önbellek).
     * Yeni model eklersen buraya da ekle; bilinmeyen model en pahalı fiyatla hesaplanır (az göstermesin).
     */
    fun price(model: String): Price = when {
        model.contains("haiku") -> PRICE_HAIKU
        else -> PRICE_SONNET
    }

    /** Ekranda gösterilen kısa model adı. */
    fun modelLabel(model: String): String = when {
        model.contains("haiku") -> "Hızlı (Haiku)"
        model.contains("sonnet") -> "Derin (Sonnet)"
        else -> model
    }

    /** İnternet araması: arama başına dolar (modelden bağımsız). */
    const val PRICE_WEB_SEARCH = 0.01

    /** Belge eli (Excel vb.) modeli; hazır belge becerisi kod çalıştırır, Haiku'dan daha sağlam sonuç verir. */
    const val DOC_MODEL = "claude-sonnet-5-5"
    /**
     * Belge becerisi + kod çalıştırma beta başlığı (Skills ve Files API betadan çıktı, başlıkları gerekmiyor).
     * Eski belge örneklerindeki başlıklar yalnızca 400/404 gelirse yedek olarak denenir.
     */
    const val DOC_BETAS = "code-execution-2025-08-25"
    const val DOC_BETAS_LEGACY = "code-execution-2025-08-25,skills-2025-10-02,files-api-2025-04-14"

    /** Görüşme özetlerini çıkaran ucuz model. */
    const val MEMORY_MODEL = "claude-haiku-5-5"
    /** Hafızada tutulacak son soru-cevap sayısı (maliyeti düşük tutar). */
    const val HISTORY_TURNS = 10
    /** Bir soruda en fazla kaç internet araması yapılsın. */
    const val WEB_SEARCH_MAX_USES = 2
    /** Günde en fazla kaç internet araması yapılsın (her arama ayrıca ücretlidir); dolunca arama aracı kapanır. */
    const val WEB_SEARCH_MAX_PER_DAY = 30

    // ---- Fikir Avcısı (idea-scout reposu) ----
    /** Fikirlerin yazıldığı GitHub reposu (GitHub Actions burada çalışır). */
    const val SCOUT_REPO = "EmirYoneyler/idea-scout"

    // ---- Staj Radarı (Youthall verisi; LinkedIn kazınmaz) ----
    /** Staj Radarı'nın günlük en iyi ilanları yazdığı repo ve dosya. */
    const val STAJ_REPO = "EmirYoneyler/staj-radari"
    const val STAJ_FILE = "inbox/internships.json"

    /** Uygulamanın derlenmiş sürümlerinin yayınlandığı repo (bilgisayarsız güncelleme). */
    const val UPDATE_REPO = "EmirYoneyler/claude-watch"
    /** Fikir kutusu kaç dakikada bir kontrol edilsin. */
    const val IDEA_POLL_MIN = 15
    /** Fikir araması yalnızca bu saatler arasında yapılır (24 saat biçimi). */
    const val IDEA_CALL_FROM = 10
    const val IDEA_CALL_TO = 22
    /** Bir günde en fazla kaç kez fikir için aransın. */
    const val IDEA_MAX_CALLS_PER_DAY = 2
    /** Emir'in istediği işlerin sonucu için arama saatleri (günlük sınır yok). */
    const val JOB_CALL_FROM = 8
    const val JOB_CALL_TO = 23
    /** Arama bu kadar saniye çalıp açılmazsa cevapsız sayılır. */
    const val IDEA_RING_SECONDS = 40

    // ---- Arama (sahte telefon görüşmesi) ----
    /** Rehberde "Claude" kişisine kaydedilen numara. */
    const val CLAUDE_NUMBER = "0000000"
    const val PHONE_ACCOUNT_ID = "claude"

    // ---- Saat uygulaması (Wear Engine) ----
    const val WATCH_PKG = "com.emir.claudewatch"
    /**
     * Saat uygulamasının parmak izi: "<bundleName>_<imza sertifikasındaki açık anahtar (ham EC noktası), base64>".
     * (Windows sertifika görüntüleyicisindeki "Ortak anahtar" alanının base64'ü.) 13 Kasım'da çift yönlü
     * çalıştığı doğrulandı. Yanlış parmak izi her iki yönü de keser (saat "Telefona ulaşılamadı" der).
     */
    const val WATCH_FINGERPRINT =
        "com.emir.claudewatch_BDrk5pQ9vbGwD1BN3UhAkfd0XJkof8LovNo4oqZEzGtknp1/sG+mq8LVZAgQDEIhddXPfKhjvALwa5B17AUJArA="
}
