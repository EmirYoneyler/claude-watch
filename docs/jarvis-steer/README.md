# Süren işe araya girme (issue 46)

Telefon tarafı bu repoda (`tools/JobTools.kt`: `job_status`, `job_note`, `job_stop`). Ajan tarafı **idea-scout** reposunda
çalışır; o repoya şu yama uygulanmalı (claude-watch PR'ı onu kendiliğinden değiştirmez):

    cd idea-scout && git apply /yol/claude-watch/docs/jarvis-steer/idea-scout.patch

Yama: `agent.yml` (run-name, araştırma işlerinde `steer/<run_id>` dalı + `inbox/running/<run_id>.json` + `.claude/settings.json`
kancaları, özete "Şu notunu aldım" satırı) ve `solver/steer_hook.py` (kopyası burada).

Akış: telefon notu `steer/<run_id>` dalındaki `inbox/steer/<run_id>.txt` dosyasına satır ekler (main'e commit yok);
PostToolUse kancası en çok dakikada bir okur, yeni satırları ajana ek bağlam verir, son 3 adımı en çok 90 sn'de bir
`inbox/running/<run_id>.json`'a yazar. Stop kancası okunmamış not varsa bitirtmez. `DUR` satırı: ajan bulduklarını özetleyip biter.
Şimdilik yalnızca araştırma işleri (repo verilmeyen); kod işlerine açmak için adım koşulundaki `inbox` koşulu ve kanca
dosyasının hedef repoya yazılması gerekir.

KONTROL ET: kanca JSON biçimi (`hookSpecificOutput.additionalContext`, Stop için `decision: block`) ve `SOLVER_GH_TOKEN`'ın
idea-scout'ta dal açma izni gerçek bir çalışmada denenmeli. Eski `steer/*` dalları zamanla silinebilir.
