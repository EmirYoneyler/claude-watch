# ClaudeWatch — API 6 (GT 3 Pro)

GT 3 serisi yalnızca API 6 paketlerini kurar. Huawei API 6 SDK'sını artık dağıtmıyor, bu yüzden bu proje
DevEco yerine [hmlwsdk](https://github.com/kqakqakqa/hmlwsdk) (Apache-2.0, saf Node.js) ile derlenir.
apiVersion `build.config.js` içinde: compile 6 / compatible 6.

## Bir kerelik kurulum (Windows, Node.js 18+)

```
cd C:\Users\Tan
git clone --recursive https://github.com/kqakqakqa/hmlwsdk.git
cd hmlwsdk
npm install
cd src\ace-loader
npm install
```

## İmza dosyaları (repoya girmez)

`cert\` klasörüne şunları koy (klasördeki .gitignore hepsini dışarıda tutar):

- `claudewatch.p12`
- AGC'den indirilen debug profili (`.p7b`)
- `signing.config.js`:

```js
export default {
  p12: "claudewatch.p12",
  password: "STORE_SIFRESI",
  p7b: "PROFIL_DOSYASI.p7b",
  certPath: "../huawei-chain-dre.pem"
};
```

`certPath` şart: hmlwsdk'nin içindeki ara sertifika Çin şubesininki ("Developer Relations CA G2"),
Türkiye hesabının sertifikası ise "Developer Relations CA G2 DRE" (Aspiegel) tarafından verilmiş. O zaman
zincir kurulamıyor, imzaya yalnızca yaprak sertifika giriyor ve saat 30 (imza doğrulanamadı) veriyor.
`huawei-chain-dre.pem` = Huawei kök + DRE ara sertifikası (herkese açık sertifikalar, DevEco'nun imzasından alındı).

## Derleme

```
cd C:\Users\Tan\AndroidStudioProjects\MyApplication\watch-app-api6
node C:\Users\Tan\hmlwsdk\bin\hmlwsdk.js build
```

Saate kurulan dosya: `build\com.emir.claudewatch-signed.hap` (telefonda `/sdcard/haps`, DevEco Assistant).
