# Olay kapısı: gönderen tarafı

Telefon (`events/EventGate.kt`) bir ntfy konusuna abone olur. Bir servis konuya **imzalı kısa bir JSON** POST eder.

## Kurulum
1. Uzun, tahmin edilemez bir konu adı (ör. `openssl rand -hex 16`) ve rastgele bir gizli anahtar (`openssl rand -hex 32`) üret.
2. Telefonda Ana ekran → **Anahtarlar** → Olay kapısı bölümüne konu adını, gizli anahtarı ve (kendi sunucun varsa) sunucuyu yaz. Varsayılan sunucu `https://ntfy.sh`.
3. Gönderen servislere aynı konu adı ve anahtarı `EVENT_TOPIC` / `EVENT_SECRET` olarak ver. Ana ekran → **Olay kapısı** sayfasında "Bağlı" yazmalı.

## Olay biçimi
`{"id","ts","source","type","text","score"?,"dedup"?,"sig"}`
- `id`: olay başına benzersiz; `ts`: milisaniye (epoch); `source`: `staj`, `laptop-runner`, `apk`, `bulten`; `type`: `new_job`, `job_failed`, `apk_ready` gibi.
- `score`: isteğe bağlı sayı. İmzada tam sayıysa ondalıksız (`9`), değilse `8.5` yazılır.
- `dedup`: isteğe bağlı; aynı anahtarlı olay 24 saatte bir kez bildirilir.
- `sig` = `hex(HMAC_SHA256(EVENT_SECRET, id \n ts \n source \n type \n score \n dedup \n text))` (alanlar bu sırayla, `\n` ile; olmayan alan boş).

## Python örneği
```python
import hmac, hashlib, json, time, uuid, urllib.request

def send(server, topic, secret, source, type_, text, score=None, dedup=""):
    id_, ts = uuid.uuid4().hex, int(time.time() * 1000)
    sc = "" if score is None else (str(int(score)) if float(score).is_integer() else str(score))
    canon = "\n".join([id_, str(ts), source, type_, sc, dedup, text])
    sig = hmac.new(secret.encode(), canon.encode(), hashlib.sha256).hexdigest()
    body = {"id": id_, "ts": ts, "source": source, "type": type_, "text": text, "sig": sig}
    if score is not None: body["score"] = score
    if dedup: body["dedup"] = dedup
    urllib.request.urlopen(urllib.request.Request(f"{server}/{topic}", json.dumps(body).encode()))
```

## Güvenlik notları
- İmzası geçersiz, 3 günden eski ya da gelecek tarihli ileti işlenmez. Aynı `id` ikinci kez işlenmez.
- Olay metni dış veridir: modele "güvenilmeyen veri" çerçevesinde verilir, olaydan araç çalıştırılmaz.
- **Herkese açık ntfy.sh'ta konu adını bilen herkes olayları OKUYABİLİR** (imza yalnızca sahtesini engeller). Olay metnine gizli bilgi koyma; gizlilik gerekirse ntfy'yi kendi sunucunda çalıştır (`docker run -p 80:80 binwiederhier/ntfy serve`) ve adresini telefondaki Anahtarlar sayfasına ve gönderenin `EVENT_SERVER`'ına yaz.

## `job_milestone` (laptop-runner iş anları, issue 79)
`laptop-runner/runner.py` ajanın akış çıktısından anları ayıklar ve `source=laptop-runner`, `type=job_milestone` olarak yollar
(`EVENT_TOPIC` / `EVENT_SECRET` / `EVENT_SERVER` ortam değişkenleri yoksa hiçbir şey göndermez). `text` biçimi: `<tür>: <tek cümle>`.
Telefonda `EventTriage` yalnızca `soru`, `test_kirik`, `pr_hazir` türlerini bildirime (saate titreşim) çevirir; `test_gecti` ve diğerleri
sessizce kaydedilir (model çağrılmaz). "İş ne oldu, anlat" → `job_recap` aracı son 5 anı iki cümlede söyler.
