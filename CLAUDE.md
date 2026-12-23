# Claude Watch — bu repoda çalışan Claude için kurallar

Telefon uygulaması (`app/`, Kotlin, programatik View'lar) + Huawei GT 3 Pro saat uygulaması
(`watch-app-api6/`, lite wearable, API 6). Emir kodu okumaz; özelliği **uygulamada görür ya da görmez**.

## Bir özellik, Emir onu bulabiliyorsa bitmiştir

Geçmişte eklenen birkaç özellik (pano widget'ı, bilek hocası, Jarvis'e kaydet) çalıştığı halde
uygulamada hiçbir yerde görünmediği için "yok" sanıldı. Yeni bir özellik eklerken hepsini yap:

1. **Araç eklediysen** `VoiceSession.init` içindeki araç listesine kaydet. Araç açıklamasında özelliğin
   **nerede** olduğunu yaz (telefon mu, saat mi, hangi sayfa); Claude bunu bilmezse Emir'e yanlış tarif verir.
2. **Yetenekler sayfasına ekle:** `FeaturePages.kt` → `SkillsActivity.groups` içine başlık + örnek cümle.
   (Eklemezsen araç yine "Yeni eklenenler"de görünür ama örneksiz kalır.)
3. **Veri tutuyorsa sayfası olsun:** kullanıcının biriktirdiği her şey (liste, geçmiş, ayar) bir sayfada
   okunabilmeli ve silinebilmeli. Sayfalar `ui/Page.kt`'deki `Page` sınıfından türer (koyu tema, sekme,
   çip, kart bileşenleri hazır); `AndroidManifest.xml`'e kaydet.
4. **Ana ekrandan ulaşılsın:** `MainActivity`'de bir kart ya da kutu (tile) o sayfayı açmalı.
5. **Elle kurulum gerekiyorsa** (widget ekleme, izin, saat uygulamasını yeniden kurma) bunu uygulamanın
   içinde adım adım göster; yalnızca PR açıklamasına yazma. Xiaomi/HyperOS kısıtlarını hesaba kat.
6. **Saatte bir ekran eklediysen** oraya nasıl gidildiği saatte yazsın (menüde kutu ya da ipucu satırı).
7. Özet dosyasında (`$SUMMARY_FILE`) özelliğin uygulamada **nerede bulunduğunu** bir cümleyle söyle.

## Saat uygulaması (lite wearable) kısıtları

- Regex literal yok, `<input>` yok (`<text onclick>` kullan), yalnızca 22/30/38 px yazı boyutu çizilir.
- `data` alan adları metot adlarıyla çakışmamalı. Derlenmiş `index.js` 48 KB'ı geçmemeli.
- Resimler ham `.bin` (BGRA) olmalı; PNG/JPEG çizilmez.
- Mesaj protokolü `WatchLink.kt` başındaki açıklamada; yeni mesaj türü eklersen orayı da güncelle.

## Diğer

- Gizli bilgi commit'leme: `local.properties`, `agconnect-services.json`, `watch-app-api6/cert/*`.
- Anahtarı `buildConfigField`, kaynak ya da GitHub secret'ı ile APK'ya koyma: repo ve sürümler herkese açık, APK'nın içi okunur.
  Yeni bir anahtar gerekirse `Keys.kt`'ye ekle; `KeysPage` (Ana ekran → Anahtarlar) sayfasından girilir, yalnızca telefonda durur.
- Claude/Anthropic logosunu kopyalama; mevcut özgün yıldız çizimi kullanılır.
- Kullanıcıya görünen bütün metinler Türkçe, sade.
