# Filo (ilk sürüm)

Zor bir işi aynı anda **N ajana** (varsayılan **2**) verir. Her ajan kendi git worktree'sinde ayrı bir dalda (`fleet/<tag>-<n>`)
`claude -p` çalıştırır. Bitince her dalda test komutu koşar; **testleri geçen ve değişikliği (eklenen+silinen satır) en küçük olan**
seçilir, sonuç kısa bir özet olarak yazılır. Eşitlikte düşük numaralı ajan kazanır. Kimse testi geçemezse "seçilen yok" der.

## Kullanım
    export CLAUDE_CODE_OAUTH_TOKEN=...      # claude setup-token ile alınan abonelik belirteci
    python3 fleet/fleet.py "işin tarifi" --test-cmd "./gradlew :app:testDebugUnitTest"
    python3 fleet/fleet.py "..." --test-cmd "..." --agents 3 --push     # 3 ajan, dalları origin'e it
    python3 -m unittest discover fleet                                  # testler

Ajan sayısı: `--agents N` ya da `FLEET_AGENTS=N` (varsayılan 2). Çıkış kodu: seçilen varsa 0, yoksa 1.

## Kimlik ve kota
- Yalnızca **Claude aboneliği belirteci** (`CLAUDE_CODE_OAUTH_TOKEN`) kullanılır. Belirteç yoksa program durur.
  `ANTHROPIC_API_KEY` ajanlara **verilmez** (çıkarılır), yani ücretli API'ye düşülmez.
- Mevcut `idea-scout/.github/workflows/agent.yml` kontrol edildi: `claude` adımında zaten `CLAUDE_CODE_OAUTH_TOKEN`
  (`secrets.CLAUDE_CODE_OAUTH_TOKEN`) kullanıyor, API anahtarı yok. Bu sürümde `agent.yml`'e dokunulmadı.
- **Tüm ajanlar aynı abonelik kotasını harcar.** 2 ajan ≈ tek ajanın yaklaşık 2 katı kota; 3 ajan ≈ 3 katı. Kota (5 saatlik/haftalık
  sınır) bitince ajanlar yarıda hata verir. Filoyu yalnızca gerçekten zor işlerde kullan.

## Tek ajanlı akışa etkisi
Yok: yeni dosyalar yalnızca `fleet/` altında; `agent.yml`, `laptop-runner/` ve uygulama koduna dokunulmadı.

## KONTROL ET / yapılmadı
- **Gerçek `claude` ile denenmedi.** Test, sahte bir `claude` betiğiyle yapıldı. `claude -p ... --dangerously-skip-permissions
  --max-turns` bayrakları `agent.yml`'den alındı; kendi bilgisayarında bir kez elle dene.
- **Kota/paralel sınır:** aynı abonelikle aynı anda 2+ `claude` çalıştırmanın hız sınırına takılıp takılmadığı **kontrol et**.
- **`--dangerously-skip-permissions`** ajana tam yetki verir; yalnızca güvendiğin bilgisayarda/sandbox'ta çalıştır (laptop-runner'daki
  Docker Sandbox ile birleştirme yapılmadı).
- **Actions'a (agent.yml) bağlanmadı**; telefon/Jarvis'ten "filo ile yap" demek henüz yok, uygulamada görünen bir özellik değil. Bunun
  için `agent.yml` girdisi + `JobTools.kt` değişikliği gerekir: **kontrol et**, bu sürüme dahil değil.
- **PR açılmaz:** `--push` yalnızca dalları iter; kazananın PR'ını elle (ya da `gh pr create --head <dal>`) aç.
- "En küçük değişiklik" yalnızca satır sayısıdır; kalite ölçütü değil. Test kapsamı zayıfsa yanlış dal seçilebilir.
- Dosya adı/yoluna göre ayrım yapılmaz; ikili dosyalar 0 satır sayılır.
