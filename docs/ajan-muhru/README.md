# Ajan dosyası mührü (issue 77) — idea-scout'a uygulanacak parça

Mühür mantığı `laptop-runner/agent_seal.py` içinde (tek kaynak). Bilgisayar koşucusu bunu doğrudan kullanır.
`idea-scout/.github/workflows/agent.yml` **bu PR'da değiştirilemedi** (başka repo); aşağıdaki adımlar idea-scout'a elle uygulanmalı.

## 1) Dosyaları idea-scout'a koy
- `laptop-runner/agent_seal.py` → `idea-scout/solver/agent_seal.py` (kopya; claude-watch'ta değişirse yeniden kopyala)
- `state/agent-seals.json` → içeriği `{}` olan boş dosya (ilk görülen repoda mühür otomatik yazılır)

## 2) agent.yml'de "Claude çalışsın" adımından ÖNCE ekle
```yaml
      - name: Ajan dosyalarını mühürle
        id: muhur
        if: inputs.repo != ''
        run: |
          set +e
          python3 scout/solver/agent_seal.py check --seals scout/state/agent-seals.json --repo "$REPO" \
            --target target --before-file "$OUT/seal-before.json" \
            --question-file "$QUESTION_FILE" --summary-file "$SUMMARY_FILE" \
            --answer "$ANSWER" --parent-id "$PARENT_ID" --jobs-file scout/inbox/jobs.json
          rc=$?
          [ "$rc" = 3 ] && echo "stopped=true" >> "$GITHUB_OUTPUT" || echo "stopped=false" >> "$GITHUB_OUTPUT"
          [ "$rc" = 0 ] || [ "$rc" = 3 ]   # başka bir hata iş akışını durdurur (mühür okunamadıysa iş başlamaz)
```
`Claude çalışsın` adımına `if: steps.muhur.outputs.stopped != 'true'` ekle. Sonuç adımı zaten
`QUESTION_FILE` doluysa durumu `question` yapar; telefon Emir'i arar. Cevap "evet benim" ise mevcut devam işi
(parent_id/answer) mührü yenileyip işi sürdürür (önceki soru "MÜHÜR SORUSU" ile başlıyorsa).

## 3) "Claude çalışsın"dan SONRA ekle (ajanın kendi değişikliği mühre işlensin)
```yaml
      - name: Ajanın kendi değişikliklerini mühre işle
        if: always() && inputs.repo != '' && steps.muhur.outputs.stopped == 'false'
        run: python3 scout/solver/agent_seal.py finish --seals scout/state/agent-seals.json --repo "$REPO" --target target --before-file "$OUT/seal-before.json"
```
Not: ajanın yazdığı hâl "beklenen" olarak kaydedilir; main'de tam bu hâl görülünce (PR birleşince) soru çıkmaz.

## 4) "Telefona bildir" adımında mühür dosyasını koru
O adım her denemede `git reset --hard origin/main` yapıyor; `reports-keep` gibi mührü de sakla ve ekle:
```bash
cp scout/state/agent-seals.json "$RUNNER_TEMP/seals-keep.json" 2>/dev/null   # adımdan önce (working-directory: scout ise state/agent-seals.json)
# döngüde reset'ten sonra:  [ -f "$RUNNER_TEMP/seals-keep.json" ] && cp "$RUNNER_TEMP/seals-keep.json" state/agent-seals.json
# git add: git add inbox/jobs.json state/agent-seals.json reports
```
Eş zamanlı iki iş mührü ezebilir (son yazan kazanır); en kötü sonuç gereksiz bir mühür sorusudur.

## DOĞRULANMADI
- agent.yml parçaları çalıştırılamadı (Actions'ta denenmedi); yalnızca Python tarafı birim testle denendi.
- Mühür yalnızca dosya DEĞİŞİMİNİ yakalar, içeriğin zararsız olduğunu kanıtlamaz.
