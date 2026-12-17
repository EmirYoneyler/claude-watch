# Bilgisayar koşucusu (issue 68, Yön 1 — en küçük hâl)

Dizüstü açıkken, devredilen işi GitHub Actions yerine bilgisayarda Docker Sandbox içinde Claude Code ile çalıştırır.
Bilgisayar kapalıysa bu program çalışmaz; işi `agent.yml` (Actions) aynen yapmaya devam eder. `agent.yml`'e dokunulmadı.

## Nasıl çalışır
1. `idea-scout/inbox/jobs.json` okunur (`gh api`; ya da `--jobs-file`).
2. `runner: "laptop"` **ve** `status: "queued"` olan kayıtlar alınır. `runner` yoksa ya da `"actions"` ise atlanır.
3. Repo klasörü `~/.claude-runner/<iş-id>/target` altına indirilir; kılavuz (`solver/PROMPT.md` ya da `RESEARCH.md`) `agent.yml`'deki
   gibi doldurulur ve `docker sandbox run claude <klasör> -- -p ...` ile çalıştırılır.
4. Commit, push ve PR **sandbox'ın dışında, bilgisayardaki `gh` ile** yapılır (GitHub anahtarı sandbox'a girmez).
5. Sonuç aynı kayda yazılır: `status` (ready/report/question/nochange/failed), `pr_url`, `summary`, `ran_on: "laptop"`.

## Kutu güvencesi (issue 71)
- Ajan yalnızca `launch_agent()` ile başlar; her zaman kutu komutuyla. Kutu yoksa (ya da `--sandbox-cmd` bir sandbox komutu değilse)
  iş **reddedilir** (`failed`, `sandboxed: false`); düz alt sürece düşülmez.
- Kutuyu başlatan sürece ANTHROPIC/GH/GITHUB/AWS/SSH/TOKEN/SECRET/API_KEY içeren ortam değişkenleri verilmez.
- Süre sınırı: `--timeout` (varsayılan 3600 sn). Biten işin kaydında `sandboxed: true` ve özette "(Kutuda çalıştı)" yazar.
- Push/PR yine kutunun dışında, bilgisayardaki `gh` ile yapılır.
- **Henüz yok:** repoyu kutunun içinde klonlama (şimdilik ana makinede klonlanıp klasör kutuya bağlanıyor), bellek sınırı,
  kit adları (Claude/GitHub kimlik kiti) — Docker belgesinden doğrulanmadı. Android emülatörü isteyen işler kutuda çalışmaz.

## Ajan dosyası mührü (issue 77)
İş başlamadan önce hedef repodaki `CLAUDE.md`, `AGENTS.md`, `.claude/**`, `.mcp.json`, `.cursorrules` dosyalarının özeti
idea-scout'taki `state/agent-seals.json` ile karşılaştırılır (`agent_seal.py`). İlk görülen repoda mühür yazılır ve iş sürer.
Fark varsa iş **başlamaz**: kayıt `question` olur, soru "MÜHÜR SORUSU: ..." diye başlar (dosya adı, `hooks`/`mcpServers`,
görünmez karakter). Emir "evet benim" derse devam işi (Actions) mührü yenileyip sürdürür. İş bitince ajanın kendi yazdığı
değişiklik "beklenen" diye mühre işlenir. `--seals-file` ile yerel dosya kullanılabilir. Ayrıntı ve agent.yml adımları: `docs/ajan-muhru/README.md`.
Sınır: mühür yalnızca değişimi yakalar. Yeniden kullanılan eski klon (`~/.claude-runner/<id>/target`) güncellenmez; bu öncesinden de böyleydi.

## Kullanım
    python3 laptop-runner/runner.py --guide-dir /yol/idea-scout/solver            # 60 sn'de bir bakar
    python3 laptop-runner/runner.py --guide-dir ... --interval 0 --dry-run          # komutu yazdır, çalıştırma
    python3 -m unittest laptop-runner/test_runner.py                                # testler

Gerekenler: `python3`, `gh` (giriş yapılmış, idea-scout'a yazma izni), `docker` + Docker Sandbox, Claude girişi.

## DOĞRULANMADI / EKSİK (telefona kurup denerken bakılacaklar)
- **Docker Sandbox komut biçimi** (`docker sandbox run claude <klasör> -- <argümanlar>`) bu geliştirme ortamında denenemedi
  (orada `docker sandbox` yok). Biçim farklıysa `--sandbox-cmd` ile değiştir. Sandbox içinde Claude oturumunun nasıl açıldığı
  (giriş / `CLAUDE_CODE_OAUTH_TOKEN`) Docker'ın belgesinden kontrol edilmeli.
- **`jobs.json` bugün bir sonuç defteri**: `agent.yml` yalnızca bitmiş işi ekliyor, `queued` kaydı yazan kimse yok. Koşucu `queued` +
  `runner: laptop` kaydı bekler; bu kaydı telefonun/Jarvis'in yazması ve `runner` seçmesi **bu işe dahil değil**.
  Elle denemek için `jobs.json`'a `{"id":"deneme-1","runner":"laptop","status":"queued","task":"...","repo":"owner/ad"}` ekle.
- **"Bilgisayar açık mı?" kararı yok**: iş `laptop` olarak işaretlenip bilgisayar kapalıysa iş bekler, Actions'a kendiliğinden düşmez.
- Telefon, kayıt `queued` iken yeni iş olarak görüp bildirim verebilir; denenmedi.
- Araştırma raporu `reports/` altına commit'lenmiyor, yalnızca `report_text` alanına kısaltılarak yazılıyor.
- Kayıt güncellemesi contents API ile yapılır; `agent.yml` ile aynı anda yazılırsa çakışma olabilir (5 kez yeniden dener).
- Tüm yeni dosyalar `laptop-runner/` altında; telefon uygulamasında görünen bir özellik değildir.

## İş anları (issue 79)
Ajan `--output-format stream-json --verbose` ile başlatılır; çıktı satır satır okunur, "soru soruyor / test kırıldı / test geçti / PR hazır"
anları olay kapısına `job_milestone` olarak gönderilir (bkz. `docs/olay-kapisi/README.md`). Gönderim için ortamda `EVENT_TOPIC` ve
`EVENT_SECRET` olmalı (koşucu sürecinde; kutuya geçmez). **Kontrol et:** akış satır biçimi Claude Code sürümüne göre değişebilir; tutmazsa
hiç an çıkmaz, iş eskisi gibi çalışır. `--no-milestones` eski düz çıktıya döner. Aynı tür an 60 sn'de bir, PR bir kez gönderilir.

## Kablolu yedek kurulum
Telefonun uygulama içi güncellemesi reddedilirse: `python laptop-runner/adb_kur.py` (en yeni APK'yı `gh` ile indirir, `adb install -r` ile kurar; `--dry-run` yalnızca komutu yazar).
