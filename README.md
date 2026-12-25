# Claude Watch (Jarvis)

Huawei GT 3 Pro saatinden sesle konuşulan kişisel asistan. Telefon uygulaması (`app/`, Kotlin) Claude API'ye
bağlanır; saat uygulaması (`watch-app-api6/`) yalnızca mikrofon, ekran ve düğme işini yapar.

## Neden Jarvis?

Anthropic'in resmî Claude saat uygulaması (şimdilik yalnızca Apple Watch) saatten konuşulan bir **sohbet kutusu**.
Jarvis ise saatten **iş bitiren** ve **seni tanıyan** bir asistan: telefondaki takvime, postaya, harcamalara ve
bildirimlere dokunabilir, kendiliğinden arayabilir, geceleri hafızasını toparlar. Hız ve ses kalitesinde resmî
uygulamayla yarışmak hedef değil; ayrışma **araçlarda ve hafızada**.

| Yetenek | Resmî Claude saat uygulaması | Jarvis |
|---|---|---|
| Takvim (`tools/CalendarTools.kt`: `list_events`, `add_event`, `delete_event`) | Yok | Etkinlik okur, ekler, siler; etkinlikten önce saati titretir |
| Posta (`tools/MailTools.kt`: `mail_search`, `mail_read`) | Yok | Gelen kutusunda arar, okur (içerik sohbet geçmişine yazılmaz) |
| Harcama (`tools/SpendTools.kt`: `harcama_ozeti`, `abonelikler`) | Yok | Banka bildirimlerinden harcama defteri ve abonelik listesi, telefonda kalır |
| Verdiğin sözler (`tools/CommitmentTools.kt`: `sozlerim`, `soz_ekle`, `soz_kapat`, `soz_ertele`) | Yok | "Cuma'ya yetiştiririm" gibi sözleri tutar, zamanı gelince hatırlatır |
| Eller (`tools/HandTools.kt`: `hand_create`, `hand_run`, `hand_list`, `hand_delete`) | Yok | Sesle tarif ettiğin küçük otomasyonları (web, belge, zamanlanmış iş) oluşturur ve çalıştırır |
| İşler (`tools/JobTools.kt`: `job_status`, `job_note`, `job_stop`, `explain_job`) | Yok | Claude Code'a devredilen işi izler, sürerken not ekler, durdurur, sonucu anlatır |
| Claude Code sesli sohbet (resmî masa başı beta; ayrıntılar kesin değil, arama başlıklarından) | Yok | Bilgisayardan uzakta, saatten ve yalnızca önemli anlarda: devredilen iş soru sorunca, test kırılınca ya da PR hazır olunca saatte tek cümle + titreşim; `job_recap` ("anlat") son 5 anı iki cümlede söyler, "dur, önce testi düzelt" diyerek `job_note` / `job_stop` ile yön verirsin |
| Geri arama (`tools/CallbackTool.kt`: `schedule_call`) | Yok | "20 dakika sonra beni ara" der; zamanı gelince Jarvis seni kendisi arar |
| Gece hafıza turu (`Dream.kt`) | Yok | Her gece günün görüşmelerini gözden geçirir, hafızayı düzenler; her değişiklik geri alınabilir, sabah okunur |
| Refleks (`Reflex.kt`) | Yok | "Saat kaç", "müziği durdur" gibi komutlar Claude'a gitmeden anında yapılır |
| Maliyet görünürlüğü (Kullanım ekranı) | Yok | Her görüşmenin maliyeti, model başına döküm, günlük harcama uyarısı |

## Sesli model seçimi

Resmî uygulamadan alınan tek özellik: konuşurken modeli seçebilmek.

- **Varsayılan: hızlı model** (`Config.MODEL_FAST`, Haiku). Günlük işler için ucuz ve çabuk.
- **"Derin düşün" ya da "acele etme"** (`Reflex.wantsDeep`) görüşmenin **ilk cümlesinde** söylenirse o görüşme
  boyunca **büyük model** (`Config.MODEL_DEEP`, Sonnet) konuşur.
- **Geçiş yalnızca görüşmenin başında olur** (`ModelChoice`). Ortada model değişirse önceki turların önbelleği
  boşa gider; bu yüzden görüşme ortasında söylenen "derin düşün" bir sonraki görüşmeye kadar modeli değiştirmez.
  Yazışmadan sesli görüşmeye devredilen konuşma da hızlı modelle sürer.
- Her geçiş `FeatureLog`'a `model_switch` olarak yazılır (araç listesinde görünmez, sayaç olarak sayılır).
- **Kullanım → Modeller** sekmesi maliyeti model başına gösterir: bugün, bu ay, görüşme başına ortalama
  (hızlı ve derin ayrı) ve kaç kez geçildiği.
- Saatin ana ekranında küçük bir etiket görünür: `Hızlı · Bugün $0.04` / `Derin · Bugün $0.31`
  (telefon → saat mesajı `M|Hızlı`, `M|Derin`; görüşme bitince `M|` ile silinir).
- Fiyatlar `Config.price()` içinde. Yeni model eklenirse oraya da yazılmalı.
- Yazılı sohbet, rüya turu ve arka plan işleri şimdilik hızlı/hafıza modelinde kalır.

## Derleme ve deneme

```
./gradlew :app:testDebugUnitTest   # birim testleri
./gradlew :app:assembleDebug       # telefon uygulaması
```

### Anahtarlar

Repoda, GitHub Actions'ta ve yayınlanan APK'da hiçbir API anahtarı yoktur. Uygulamayı kurduktan sonra
**Ana ekran → Anahtarlar** sayfasından bir kez girilir; yalnızca o telefonda saklanır, yedeğe girmez (`Keys.kt`).

- **Claude anahtarı:** zorunlu, [Claude Console](https://console.anthropic.com/settings/keys)'dan alınır.
- **GitHub anahtarı:** fikir kutusu, devredilen işler ve PR'lar için; uygulama güncellemesi için gerekmez (repo açıksa).
- **Olay kapısı:** isteğe bağlı konu adı ve gizli anahtar, bkz. `docs/olay-kapisi/README.md`.

`build.yml`, APK'nın içinde anahtara benzeyen bir şey bulursa sürümü yayınlamaz.

### Android geliştirici doğrulaması (Ocak 2027)

Google, Play dışından kurulan uygulamalar için geliştirici kaydı istemeye başlıyor. Jarvis Play'den değil,
GitHub Actions'ın derlediği APK ile (`Updater.kt`) güncellendiği için kayıtsız kalırsa güncelleme engellenebilir.
Tarihler, kapsam ve kurallar ülkeye/sürüme göre değişir; aşağıdakilerin hiçbiri kesin bilgi değildir.

- **Kayıt hesabı:** Android Developer Console'da hesabı Emir açar (kimlik bilgisi ister). Hobi/öğrenci hesabının
  cihaz sınırı ve Türkiye'nin hangi dalgada olduğu: *resmi yardım sayfasından kontrol et.*
- **İmza anahtarı:** Tescil edilen sertifika, `DEBUG_KEYSTORE_B64` GitHub gizli değişkenindeki anahtardır
  (Settings → Secrets → Actions). Anahtar repoya yazılmaz; yedeğini Emir güvenli bir yerde tutar. Her derlemenin
  logunda "Imza parmak izini yazdir" adımı SHA-256 parmak izini gösterir; kayıtta bu verilir. Anahtar değişirse
  üstüne kurulum ve kayıt bozulur.
- **Paket adı:** `com.emir.watchbttest` (deneme adından kalma). Değiştirmek ayrı bir uygulama olur; karar ve taşıma
  adımları için `docs/gelistirici-dogrulama.md`.
- **Engellenirse:** Telefon "Güncelleme kurulamadı, bilgisayardan kur" der (saatte de görünür, hata günlükte).
  Telefonu USB ile bağlayıp `python laptop-runner/adb_kur.py` çalıştır (`gh` ve `adb` gerekir). Kablolu kurulumun
  muaf kalıp kalmadığı: *resmi yardım sayfasından kontrol et.*
- Telefon Google hizmetsiz bir Huawei ise bu kural büyük olasılıkla uygulanmaz (*kontrol et*); o zaman yalnızca imza sabitleme kalır.

Saat uygulaması `.github/workflows/watch.yml` ile derlenir (kısıtlar için `CLAUDE.md`). Gizli dosyalar
(`local.properties`, `agconnect-services.json`, `watch-app-api6/cert/*`) repoda tutulmaz.
