# Geliştirici doğrulaması: kararlar Emir'e kalıyor

Kesin bilgi değildir; her madde için resmi Android Developer Console yardım sayfasını kontrol et.

## Kararlar (hiçbiri verilmedi)
1. **Paket adı:** `com.emir.watchbttest` kalsın mı, `com.emir.jarvis` gibi kalıcı bir ada mı geçilsin?
   Öneri: kayıttan ÖNCE karar ver; tescilden sonra değiştirmek zorlaşır. Ama kod şimdilik değiştirilmedi.
2. **Hesap:** hobi/öğrenci hesabı açmak (kimlik ister) Emir'de. Türkiye tarihi ve cihaz sınırı: yardım sayfasından kontrol et.
3. **Telefon Google hizmetsiz bir Huawei mi?** Emir'e sorulacak. Öyleyse kural uygulanmayabilir; yalnızca imza sabitleme kalır.

## Paket adı değişirse taşıma (eski uygulama ayrı sayılır)
- `app/build.gradle.kts` içinde `applicationId` değişir (`namespace` kalabilir; kod paketi taşımak şart değil).
- Hafıza ve ayarlar `filesDir` ve SharedPreferences'ta; yeni uygulamaya otomatik geçmez.
- Tek seferlik dışa/içe aktarma gerekir (HENÜZ YAZILMADI): eski uygulama `filesDir/memories` ve ayarları tek dosyaya
  yazar, yeni uygulama okur. Eski uygulama silinmeden önce yapılmalı.
- Eski uygulama kendini yeni pakete güncelleyemez; yeni APK ayrı kurulur, `UPDATE_REPO` aynı kalır.
- Huawei Wear Engine / HMS App ID paket adına bağlı olabilir: AppGallery Connect'te yeniden kontrol et.
- Google girişi (Gmail izni) paket adı + imza parmak iziyle bağlı; yeniden tanımlanır.

## İmza
Workflow zaten `DEBUG_KEYSTORE_B64` gizli değişkenindeki aynı anahtarla imzalıyor (yoksa yayınlamıyor). Anahtarı koda yazma.
