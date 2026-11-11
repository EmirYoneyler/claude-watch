# ClaudeWatch – eski DevEco 3.1 (OpenHarmony API 9) için dosyalar

GT 3 serisi saatler yeni DevEco ile derlenen uygulamayı "40. Invalid configuration file format" ile reddediyor.
Bu klasör, DevEco 3.1'deki `[Lite]Empty Ability` projesine (ClaudeWatch2) kopyalanacak dosyaları içerir:

- `common/wearengine.js` → `entry/src/main/js/MainAbility/common/wearengine.js`
  (`@system.wearengine` artık `requireModule` ile çalışırken yükleniyor; eski derleyici hatası çözülür)
- `pages/index/index.*` → `entry/src/main/js/MainAbility/pages/index/`

config.json'da `metaData` / `supportLists` OLMASIN (GT 3 sınıfı saatlerde donmaya yol açıyor).
