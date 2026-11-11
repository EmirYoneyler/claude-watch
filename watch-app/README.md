# ClaudeWatch (saat uygulaması)

Huawei Lite Wearable (Watch GT serisi) için konuşma ekranı. Telefondaki Claude Watch uygulaması Wear Engine ile
mesaj gönderir, saat konuşmayı sayfa sayfa gösterir.

Bu klasör hazır bir **DevEco Studio** projesidir (yeni DevEco, FA modeli, `liteWearable`).
DevEco'da **File → Open** ile bu `watch-app` klasörünü aç. Paket adı: `com.emir.claudewatch`.

Temel: [sportwatch-wear-engine-lite-wearable-to-mobile](https://github.com/Explore-In-HMOS-Wearable/sportwatch-wear-engine-lite-wearable-to-mobile) (MIT)
ve Huawei Wear Engine lite wearable SDK (`pages/wearenginesdk/wearengine.js`).

## GT 3 serisi (eski saat yazılımı) notu
Eski lite paket yükleyici simgeleri `media/icon.bin` ve `media/icon_small.bin` adıyla arar; yeni DevEco
(API 10+) yalnızca `icon.png.bin` üretir ve kurulum "40. Invalid configuration file format" ile düşer.
Bu yüzden uygulama simgesi `appicon.png`, yanında hazır dönüştürülmüş `icon.bin` (114x114) ve
`icon_small.bin` (41x41) var. `config.json`'da `metaData/supportLists` yok (GT 3 sınıfında donma yapıyor).
