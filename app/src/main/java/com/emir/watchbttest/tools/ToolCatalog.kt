package com.emir.watchbttest.tools

/**
 * Araç çekmecesi: hangi araç her istekte modele gider (çekirdek), hangisi çekmecede durup gerektiğinde
 * Anthropic'in araç arama aracıyla bulunur (deferred).
 *
 * Çekirdek: sık kullanılan ve bulunamazsa can sıkan araçlar. Geri kalan her şey çekmecededir; yeni eklenen
 * araç da (Jarvis'in elleri dahil) kendiliğinden çekmeceye girer. Çekmeceye giren araç için aşağıdaki
 * [KEYWORDS] listesine Türkçe anahtar kelime eklenmeli (ToolCatalogTest bunu denetler): araç araması
 * kelime eşleşmesiyle çalışır, açıklama İngilizceye yakın kalırsa Türkçe konuşma aramada bulamaz.
 *
 * Onay ve geri alma kuralları araç nesnesinde durur (needsConfirmation, undo); çekmeceye taşımak onları
 * değiştirmez, çünkü araç çağrılınca ClaudeClient yine kayıtlı araç nesnesini çalıştırır.
 */
object ToolCatalog {

    /** Her istekte yüklü kalan araçlar. */
    val CORE: Set<String> = linkedSetOf(
        "set_timer", "set_alarm",      // saat
        "get_weather",                 // hava
        "play_music",                  // müzik
        "memory", "remember",          // hafıza
        "undo_last",                   // geri al
        "schedule_call",               // geri arama
        "job_status",                  // iş durumu
        "end_call"                     // görüşmeyi kapatma: aranırsa bulunamayan bir araç olmamalı
    )

    /** Çekmecedeki araçların Türkçe anahtar kelimeleri (açıklamanın sonuna eklenir). */
    val KEYWORDS: Map<String, String> = mapOf(
        "abonelikler" to "abonelik, aylık ödeme, para, harcama, Netflix, Spotify",
        "harcama_ozeti" to "harcama, para, ne kadar harcadım, bütçe, ödeme, banka",
        "add_course" to "ders, çalışma, konu ekle, sınav, bilek hocası, öğren",
        "quiz_me" to "soru sor, beni test et, çalışma, ders, sınav, tekrar",
        "answer_question" to "çalışma cevabı, puanla, doğru mu, ders sorusu, cevabım",
        "weak_topics" to "zayıf konu, hangi konuda zayıfım, çalışma, ders",
        "answer_job" to "iş sorusu, cevap ver, arka plan işi, devam et, evet hayır",
        "bildirim_ara" to "bildirim, mesaj, WhatsApp, gelen mesaj ara, kim yazdı",
        "kacirdiklarim" to "kaçırdıklarım, bildirim, kaçan mesaj, ne geldi, okunmamış",
        "cancel_task" to "durdur, iptal et, işi bırak, vazgeç, arka plan işi",
        "delegate_task" to "iş ver, kodla, arka planda yap, Claude Code, geliştir, hazırla, proje değişikliği",
        "start_web_job" to "internette araştır, web işi, siteye bak, sayfa incele, araştırma işi, tarayıcı",
        "explain_job" to "işi anlat, ne yaptı, iş açıklaması, sonuç özeti, iş neden",
        "job_note" to "işe not ekle, iş notu, yeni talimat, ek istek",
        "job_recap" to "anlat, iş ne oldu, son durum, bilgisayardaki iş, test kırıldı, soru sordu, önemli anlar",
        "job_stop" to "işi durdur, işi bitir, iptal, arka plan işi",
        "open_file_part" to "dosya parçası, devamını oku, uzun dosya, bölüm aç",
        "mark_review_asked" to "haftalık tekrar, hafıza tekrarı, soruldu, tekrar sorusu",
        "save_job_lesson" to "ders çıkar, iş dersi, bundan sonra, hatırla, öğrenilen",
        "read_report" to "rapor, raporu oku, bitmiş iş, sonuç, analiz",
        "list_projects" to "projeler, projelerim, depo, repo, hangi projeler",
        "create_repo" to "yeni proje, repo oluştur, depo aç, GitHub",
        "create_github_issue" to "issue aç, GitHub, görev ekle, hata kaydı, yapılacak, fikir issue",
        "get_pull_requests" to "PR, pull request, birleştirilecek, onay bekleyen, değişiklik önerisi",
        "merge_pull_request" to "birleştir, PR birleştir, onayla, yayınla, merge",
        "get_ideas" to "fikir, fikirler, Fikir Avcısı, yeni fikir, öneri, ne var",
        "idea_feedback" to "fikir geri bildirimi, fikri beğendim, beğenmedim, fikre puan, ilgilendirmiyor",
        "save_idea" to "fikri kaydet, fikir ekle, not al fikir, aklıma geldi",
        "forget" to "unut, sil, hafızadan çıkar, bunu unut, bilgiyi kaldır",
        "undo_dream" to "rüyayı geri al, gece hafıza değişikliği, hafıza geri, gece düzeni",
        "changes_today" to "bugün ne değişti, yaptıkların, neler yaptın, işlem kaydı, geri alınabilir",
        "yanlis_anladim" to "yanlış anladın, yanlış araç, hata yaptın, öyle demedim, düzelt",
        "kural_karari" to "kural, öğrenilen kural, kuralı kabul et, reddet, yanlış anladım kuralı",
        "past_conversation" to "geçmiş konuşma, daha önce ne konuştuk, dün ne dedim, eski sohbet, hatırlıyor musun",
        "eklenen_dosya" to "eklenen dosya, paylaştığım dosya, PDF, belge oku, dosya içeriği",
        "make_document" to "belge hazırla, Word, Excel, sunum, PDF oluştur, doküman, tablo yap",
        "list_events" to "takvim, etkinlik, toplantı, bugün ne var, yarın programım, randevu",
        "add_event" to "takvime ekle, etkinlik ekle, toplantı koy, randevu ekle, hatırlat",
        "delete_event" to "takvimden sil, etkinliği kaldır, toplantıyı iptal et, randevu sil",
        "mail_search" to "posta, e-posta, mail, gelen kutusu, ara, mesaj bul",
        "mail_read" to "maili oku, e-postayı oku, posta içeriği, mailin devamı",
        "staj_cevaplari" to "staj, başvuru cevabı, staj cevapları, mail cevabı, şirket yanıtı",
        "list_internships" to "staj, staj ilanı, başvurular, staj listesi, iş ilanı",
        "keyboard" to "klavye, yaz, Jarvis klavyesi, yazı yazdır, metin gir",
        "panel_set" to "pano, widget, ana ekran, panel, göstergeyi ayarla",
        "panel_add_row" to "pano satırı, widget'a ekle, panele ekle, ana ekran satırı",
        "panel_clear" to "panoyu temizle, widget kaldır, paneli boşalt",
        "soz_ekle" to "söz, taahhüt, yetiştiririm, yapacağım, söz verdim, söz ekle",
        "sozlerim" to "sözlerim, taahhütlerim, ne sözler verdim, yetiştirecek, bekleyen söz",
        "soz_kapat" to "sözü kapat, yaptım, tamamlandı, söz bitti, yetiştirdim",
        "soz_ertele" to "sözü ertele, süre uzat, yetiştiremedim, sonraya at, söz tarihi",
        "hazirlik_cevap" to "hazırlık, toplantıya hazırlık, hazırlık sorusu, brifing cevabı, görüşme hazırlığı",
        "olay_kurali_ekle" to "olay kuralı, otomatik ara, bildirimde ara, olay kapısı kuralı, ne zaman ara",
        "olay_kapisi" to "olay kapısı, arama durumu, kaç kez aradı, servis olayı, otomatik arama",
        "hand_create" to "el yaz, yeni el, otomasyon, kod yaz, zamanlı iş, Jarvis eli",
        "hand_run" to "eli çalıştır, el çalıştır, otomasyonu başlat",
        "hand_list" to "ellerim, hangi ellerim var, otomasyonlar, el listesi",
        "hand_delete" to "eli sil, otomasyonu sil, eli kaldır"
    )

    /** Tool search aracının tipi (BM25: kelime eşleşmesi; Türkçe anahtar kelimelerle iyi çalışır). */
    const val SEARCH_TYPE = "tool_search_tool_bm25_20251119"
    const val SEARCH_NAME = "tool_search_tool_bm25"

    fun isCore(name: String) = name in CORE

    /**
     * Araç aramasının desteklendiği modeller. KONTROL ET: Haiku 5.5 ve Sonnet 5.5 için destek dokümanda
     * açıkça doğrulanamadı; sürüm ailesine göre izin veriliyor. Desteklemeyen model API'den 400 döndürürse
     * [ToolRegistry] çekmeceyi kapatıp eski tam listeye döner.
     */
    fun supportsToolSearch(model: String): Boolean {
        val m = model.lowercase()
        return listOf("sonnet-4", "sonnet-5", "opus-4", "opus-5", "haiku-4-5", "haiku-5", "fable", "mythos").any { it in m }
    }

    /** Çekmecedeki bir aracın modele giden açıklaması: asıl açıklama + Türkçe anahtar kelimeler. */
    fun searchableDescription(name: String, description: String): String {
        val k = KEYWORDS[name] ?: return description
        return "$description Anahtar kelimeler: $k."
    }
}
