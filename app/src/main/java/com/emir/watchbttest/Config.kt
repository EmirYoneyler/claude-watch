package com.emir.watchbttest

/** Uygulamanın tüm ayarları tek yerde. */
object Config {

    // ---- Claude ----
    /** Hızlı ve ucuz model. Daha zeki cevap için "claude-sonnet-5-5" yapılabilir. */
    const val MODEL = "claude-haiku-5-5" // daha akıllı ama birkaç kat pahalı: "claude-sonnet-5-5"
    /**
     * API bir üst sınır istiyor; pratikte sınırsız olacak kadar yüksek tutuldu.
     * Cevabın uzunluğunu sistem mesajı belirler. Kullanılmayan kısım ücretlendirilmez.
     */
    const val MAX_TOKENS = 16000
    /**
     * Kullanım ekranı için fiyatlar (dolar / 1 milyon token): Claude Haiku 5.5, 100 bin token altı istemler,
     * 5 dakikalık önbellek. Modeli değiştirirsen bunları da güncelle. İnternet araması: arama başına.
     */
    const val PRICE_INPUT = 0.10
    const val PRICE_OUTPUT = 0.50
    const val PRICE_CACHE_WRITE = 0.125
    const val PRICE_CACHE_READ = 0.01
    const val PRICE_WEB_SEARCH = 0.01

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
     * Saat uygulamasının parmak izi: "<bundleName>_<imza sertifikasının açık anahtarı, base64>".
     * Huawei'nin belgesi anahtarın hangi biçimde olduğunu net söylemiyor; iki aday var
     * (ham EC noktası ve SubjectPublicKeyInfo). WatchLink gönderim reddedilirse sıradakine geçer.
     */
    val WATCH_FINGERPRINTS = listOf(
        "com.emir.claudewatch_BDrk5pQ9vbGwD1BN3UhAkfd0XJkof8LovNo4oqZEzGtknp1/sG+mq8LVZAgQDEIhddXPfKhjvALwa5B17AUJArA=",
        "com.emir.claudewatch_MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEOuTmlD29sbAPUE3dSECR93RcmSh/wui82jiipkTMa2SenX+wb6arwtVkCBAMQiF11c98qGO8AvBrkHXsBQkCsA=="
    )
}
