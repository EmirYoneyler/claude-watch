# Jarvis web eli (issue #54) — ilk sürüm: yalnızca salt okunan işler

## Telefon tarafı (bu repoda, hazır)
- `start_web_job` aracı (`tools/WebTools.kt`): `url` + `what` alır, giriş/şifre/gönderme/iptal/ödeme içeren istekleri **reddeder**,
  görevi `[WEB-ELİ]` ile başlayan sabit kurallı bir metne çevirip normal `agent.yml` işi olarak başlatır (araştırma modu, `repo` boş).
- Telefon bir işin web işi olduğunu `jobs.json` içindeki `task` alanının `[WEB-ELİ]` ile başlamasından anlar.
- Ajan soru bırakırsa (`status: question`) ve işte `screenshot` alanı (idea-scout deposunda dosya yolu) varsa telefon
  görüntüyü indirip `PhotoToWatch.sendBytes` ile saate yollar; cevap mevcut `answer_job` (parent_id/answer) yoluyla gider.
- Sayfa: ana ekran → **Web eli** (`WebActivity`): işler, sorular, ekran görüntüsünü saate yolla, listeden sil.
- Saat uygulamasında değişiklik yok (var olan fotoğraf mesajı kullanılıyor).

## idea-scout tarafı (BU PR'da yok — ayrı depo, elle yapılacak)
`agent.yml` içinde, `Claude çalışsın` adımından önce, yalnızca görev `[WEB-ELİ]` ile başlıyorsa:
```yaml
      - name: Tarayıcıyı kur (web eli)
        if: startsWith(inputs.task, '[WEB-ELİ]') || startsWith(env.TASK, '[WEB-ELİ]')
        run: |
          npm install -g @playwright/mcp playwright
          npx playwright install --with-deps chromium
          mkdir -p "$OUT/shots"
          claude mcp add playwright -- npx @playwright/mcp@latest --headless --output-dir "$OUT/shots"
```
- Ekran görüntülerini `inbox/web/<job-id>/NN.png` olarak commit'le (`out/shots` → depoya), `jobs.json` kaydına
  `"screenshot": "inbox/web/<job-id>/NN.png"` yaz (soru bırakılan görüntü).
- Şifre/çerez/oturum: ilk sürümde hiç yok; secret'lar tarayıcıya verilmez, görev metnine ve rapora yazılmaz.
- Bitişte `out/shots` içinde kişisel bilgi (TC no, adres, kart) varsa commit'leme.

## Riskler (denenmedi)
Bu ortamda tarayıcı ile gerçek bir Türk sitesi denenmedi. GitHub Actions makineleri yurt dışı (ABD) adreslidir;
Yurtiçi, MNG, PTT vb. bazı siteler bunları ya da otomatik tarayıcıyı engelleyebilir, doğrulama kutusu (captcha) çıkabilir.
Kural: aşmaya çalışma, ekran görüntüsüyle "engellendi" de. Önce 2-3 kargo sitesi elle denenmeli.

## Sonraki aşama (yapılmadı)
Abonelik iptali (`SpendTools` tekrar eden çekimler → iptal akışı, şifreli oturum çerezi, `ActionJournal` kaydı).
