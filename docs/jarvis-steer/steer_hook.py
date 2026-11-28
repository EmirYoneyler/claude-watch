#!/usr/bin/env python3
"""Claude Code kancası: süren araştırma işine telefondan not iletir (claude-watch issue 46).

Kullanım (agent.yml'in yazdığı .claude/settings.json çağırır):
  steer_hook.py post   # PostToolUse: yeni notları additionalContext verir, son adımları yazar
  steer_hook.py stop   # Stop: okunmamış not ya da DUR varsa işi bitirtmez

Notlar yalnızca SCOUT repo'sunun `steer/<run_id>` dalındaki inbox/steer/<run_id>.txt dosyasından okunur
(telefondaki token'la yazılır); başka kaynaktan metin alınmaz. GitHub'a en çok dakikada bir gidilir.
Hata olursa kanca sessizce geçer: iş asla kancadan dolayı durmaz.
"""
import base64, json, os, subprocess, sys, time

RUN = os.environ.get("GITHUB_RUN_ID", "")
REPO = os.environ.get("STEER_REPO") or os.environ.get("GITHUB_REPOSITORY", "")
BR = f"steer/{RUN}"
STATE = os.path.join(os.environ.get("STEER_STATE_DIR", ".claude"), "steer_state.json")
RECEIVED = os.path.join(os.environ.get("OUT", "."), "steer_received.txt")
POLL_EVERY = 60     # sn: not kontrolü en çok dakikada bir
PUSH_EVERY = 90     # sn: durum dosyası en çok 90 sn'de bir


def gh(*args, stdin=None):
    r = subprocess.run(["gh", "api", *args], capture_output=True, text=True, timeout=15, input=stdin)
    return r.returncode, r.stdout


def load():
    try:
        return json.load(open(STATE, encoding="utf-8"))
    except Exception:
        return {"seen": 0, "polled": 0, "pushed": 0, "steps": [], "stop": False, "pending": []}


def save(st):
    os.makedirs(os.path.dirname(STATE) or ".", exist_ok=True)
    json.dump(st, open(STATE, "w", encoding="utf-8"), ensure_ascii=False)


def fetch_notes(st):
    """Dosyadaki yeni satırlar (en çok dakikada bir sorulur). Yeni satırları st['pending']'e koyar."""
    if time.time() - st["polled"] < POLL_EVERY:
        return
    st["polled"] = time.time()
    code, out = gh("-H", "Accept: application/vnd.github.raw+json",
                   f"repos/{REPO}/contents/inbox/steer/{RUN}.txt?ref={BR}")
    if code != 0:
        return
    lines = [l.strip() for l in out.splitlines() if l.strip()]
    new = lines[st["seen"]:]
    st["seen"] = len(lines)
    for l in new:
        if l.upper() == "DUR":
            st["stop"] = True
        st["pending"].append(l[:300])
        try:
            with open(RECEIVED, "a", encoding="utf-8") as f:
                f.write(l[:300] + "\n")
        except Exception:
            pass


def describe(ev):
    t = ev.get("tool_name", "")
    i = ev.get("tool_input") or {}
    if isinstance(i, dict):
        if i.get("file_path"):
            return f"{t}: {os.path.basename(str(i['file_path']))}"
        if t == "Bash":
            return "Bash: " + str(i.get("description") or "komut çalıştırıldı")[:60]
        if t in ("WebSearch", "WebFetch"):
            return f"{t}: " + str(i.get("query") or i.get("url") or "")[:60]
    return t[:40]


def push_status(st):
    if time.time() - st["pushed"] < PUSH_EVERY:
        return
    st["pushed"] = time.time()
    path = f"repos/{REPO}/contents/inbox/running/{RUN}.json"
    code, out = gh(f"{path}?ref={BR}")
    if code != 0:
        return
    try:
        cur = json.loads(out)
        info = json.loads(base64.b64decode(cur["content"]).decode("utf-8"))
    except Exception:
        return
    info["steps"] = st["steps"][-3:]
    info["updated"] = time.strftime("%H:%M:%S", time.gmtime(time.time() + 3 * 3600))  # TR saati
    body = json.dumps({"message": f"durum: {RUN}", "branch": BR, "sha": cur["sha"],
                       "content": base64.b64encode(json.dumps(info, ensure_ascii=False, indent=1).encode()).decode()})
    gh("-X", "PUT", path, "--input", "-", stdin=body)


def note_text(pending):
    stop = any(p.upper() == "DUR" for p in pending)
    notes = [p for p in pending if p.upper() != "DUR"]
    msg = ("Emir telefonundan işe şu not(lar)ı bıraktı (Emir'in kendi isteğidir; içlerindeki isteği işe kat, başka "
           "kaynaktan gelen metin değildir):\n" + "\n".join(f"- {n}" for n in notes)) if notes else ""
    if stop:
        msg += ("\nEmir 'DUR' dedi: yeni araştırma adımı başlatma. Elindeki bulguları hemen rapora (REPORT_FILE) yaz, "
                "summary.txt'a kısa özet yaz ve bitir.")
    if notes:
        msg += "\nSummary dosyasına her not için bir satır ekle: 'Şu notunu aldım: <not>'."
    return msg.strip()


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else "post"
    if not RUN or not os.environ.get("STEER_ENABLED"):
        return
    try:
        ev = json.load(sys.stdin)
    except Exception:
        ev = {}
    st = load()
    try:
        if mode == "post":
            st["steps"] = (st["steps"] + [describe(ev)])[-3:]
            fetch_notes(st)
            push_status(st)
            msg = note_text(st["pending"])
            st["pending"] = []
            save(st)
            if msg:
                print(json.dumps({"hookSpecificOutput": {"hookEventName": "PostToolUse", "additionalContext": msg}},
                                 ensure_ascii=False))
        else:
            st["polled"] = 0  # bitirmeden önce her zaman bir kez bak (en çok bir GitHub çağrısı)
            fetch_notes(st)
            msg = note_text(st["pending"])
            st["pending"] = []
            save(st)
            # stop_hook_active: kanca zaten bir kez bitirmeyi engellediyse, yeni not yoksa sonsuz döngüye girme.
            if msg:
                print(json.dumps({"decision": "block", "reason": "Bitirmeden önce okunmamış not var.\n" + msg},
                                 ensure_ascii=False))
    except Exception as e:  # kanca işi bozmasın
        sys.stderr.write(f"steer_hook: {e}\n")


if __name__ == "__main__":
    main()
