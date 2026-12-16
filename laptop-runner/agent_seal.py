#!/usr/bin/env python3
"""Ajan dosyası mührü (claude-watch issue 77).

Devredilen kod işi, hedef repodaki Claude'un otomatik okuduğu dosyalar (CLAUDE.md, AGENTS.md, .claude/**,
.mcp.json, .cursorrules) Emir'in son onayladığı hâlden farklıysa BAŞLAMAZ; Emir'e tek bir "mühür sorusu" sorulur.
Aynı dosya hem bilgisayar koşucusu (runner.py) hem de idea-scout/agent.yml tarafından kullanılır.

Mühür dosyası (idea-scout/state/agent-seals.json):
  { "owner/repo": { "files": {"CLAUDE.md": "<sha256>", ...}, "approved_at": "...",
                    "pending": {"CLAUDE.md": ["<sha256>"]} } }
`pending`: ajanın kendi işinde yazdığı (henüz birleşmemiş) hâller. Bir sonraki işte repoda tam bu hâl görülürse
(PR birleşmiştir) soru çıkmaz ve mühür yenilenir; böylece her işte gereksiz soru çıkmaz.

DİKKAT: Mühür yalnızca DEĞİŞİMİ yakalar; içeriğin zararsız olduğunu kanıtlamaz.
Yalnızca standart kütüphane. Kullanım: bkz. main().
"""
import argparse, base64, hashlib, json, os, re, subprocess, sys, time, unicodedata
from datetime import datetime, timedelta, timezone

QUESTION_MARK = "MÜHÜR SORUSU"  # telefon bu etiketle ayırır (IdeaInbox.isSealQuestion)
NAMES = {"CLAUDE.md", "AGENTS.md", ".cursorrules", ".mcp.json"}  # her klasörde aranır
TREES = (".claude",)  # kökte; altındaki her dosya mühürlenir
PRUNE = {".git", "node_modules", ".gradle", "build", ".runner-out", "__pycache__"}
EXIT_STOPPED = 3
PENDING_CAP = 20

# Görünmez / yön değiştiren karakterler (ZWJ emoji'de meşru olduğu için 200D hariç)
_INVISIBLE = set(range(0x202A, 0x202F)) | set(range(0x2066, 0x206A)) | {0x200B, 0x200C, 0x2060, 0xFEFF, 0x00AD} \
    | set(range(0xE0000, 0xE0080))


def now():
    return datetime.now(timezone(timedelta(hours=3))).isoformat(timespec="seconds")


# ---------- özet çıkarma ----------

def _sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def digest_tree(root):
    """{göreli/yol: sha256}: mühürlenen ajan dosyalarının özeti."""
    out = {}
    for dp, dns, fns in os.walk(root):
        rel_dir = os.path.relpath(dp, root)
        dns[:] = sorted(d for d in dns if d not in PRUNE)
        for fn in fns:
            rel = fn if rel_dir == "." else os.path.join(rel_dir, fn)
            rel = rel.replace(os.sep, "/")
            if fn in NAMES or any(rel.startswith(t + "/") for t in TREES):
                try:
                    out[rel] = _sha(os.path.join(dp, fn))
                except OSError:
                    out[rel] = "okunamadi"
    return dict(sorted(out.items()))


# ---------- içerik incelemesi ----------

def _has_key(obj, key):
    if isinstance(obj, dict):
        return key in obj or any(_has_key(v, key) for v in obj.values())
    if isinstance(obj, list):
        return any(_has_key(v, key) for v in obj)
    return False


def inspect_text(rel, text):
    """Bir dosyadaki dikkat çekenler: {'hooks': bool, 'mcpServers': bool, 'invisible': [kod noktaları]}."""
    info = {"hooks": False, "mcpServers": False, "invisible": []}
    body = text[1:] if text.startswith("﻿") else text
    if rel.endswith(".json"):
        try:
            data = json.loads(body)
            info["hooks"], info["mcpServers"] = _has_key(data, "hooks"), _has_key(data, "mcpServers")
        except ValueError:
            info["hooks"], info["mcpServers"] = '"hooks"' in body, '"mcpServers"' in body
    elif rel.endswith(".md") and body.startswith("---"):  # skill / komut başlığı (frontmatter)
        head = body.split("\n---", 1)[0]
        info["hooks"] = bool(re.search(r"^hooks\s*:", head, re.M))
    seen = sorted({"U+%04X" % ord(c) for c in body if ord(c) in _INVISIBLE or
                   (unicodedata.category(c) == "Cc" and c not in "\n\r\t")})
    info["invisible"] = seen[:6]
    return info


def read_text(path):
    try:
        with open(path, "rb") as f:
            return f.read().decode("utf-8", errors="replace")
    except OSError:
        return ""


# ---------- karşılaştırma ----------

def compare(entry, current):
    """Mühürle şimdiki durumu karşılaştırır. Döner: (farklar, kabul_edilenler).
    farklar: {dosya: 'değişti'|'yeni'|'silindi'}; kabul_edilenler: ajanın daha önce yazdığı (pending) hâle denk gelenler."""
    sealed = (entry or {}).get("files", {})
    pending = (entry or {}).get("pending", {})
    diffs, accepted = {}, []
    for f in sorted(set(sealed) | set(current)):
        a, b = sealed.get(f), current.get(f)
        if a == b:
            continue
        if (b or "-") in pending.get(f, []):
            accepted.append(f)
            continue
        diffs[f] = "yeni" if a is None else "silindi" if b is None else "değişti"
    return diffs, accepted


def build_question(repo, diffs, target):
    """Emir'e sorulacak tek soru. Dosya içeriği ya da sır değeri yazılmaz; yalnızca ad ve işaretler."""
    parts, invis, hooks, mcp = [], {}, [], []
    for f, kind in diffs.items():
        note = [kind]
        if kind != "silindi":
            info = inspect_text(f, read_text(os.path.join(target, f)))
            if info["hooks"]:
                note.append("'hooks' anahtarı var")
                hooks.append(f)
            if info["mcpServers"]:
                note.append("'mcpServers' anahtarı var")
                mcp.append(f)
            if info["invisible"]:
                note.append("görünmez karakter: " + " ".join(info["invisible"]))
                invis[f] = info["invisible"]
        parts.append(f"{f} ({', '.join(note)})")
    shown = "; ".join(parts[:6]) + (f"; ve {len(parts) - 6} dosya daha" if len(parts) > 6 else "")
    warn = ""
    if hooks or mcp or invis:
        warn = " Dikkat: " + ", ".join(
            x for x in ("komut çalıştırabilen 'hooks'" if hooks else "", "dış sunucu 'mcpServers'" if mcp else "",
                        "görünmez karakter" if invis else "") if x) + " içeren dosya var."
    return (f"{QUESTION_MARK}: {repo} reposunda ajan dosyaları onayladığın hâlden farklı: {shown}.{warn} "
            f"Bunu sen mi yaptın? 'Evet benim' dersen mührü yenileyip işi başlatırım; değilse iş başlamaz.")


def is_yes(answer):
    a = (answer or "").lower()
    if any(w in a for w in ("hayır", "hayir", "değil", "degil", "yapmadım", "yapmadim", "bilmiyorum", "vazgeç", "vazgec")):
        return False
    return any(w in a for w in ("evet", "benim", "ben yaptım", "ben yaptim", "onaylıyorum", "onayliyorum"))


def is_seal_question(text):
    return (text or "").lstrip().startswith(QUESTION_MARK)


# ---------- mühür deposu ----------

class FileStore:
    def __init__(self, path):
        self.path = path

    def update(self, fn):
        try:
            with open(self.path, encoding="utf-8") as f:
                seals = json.load(f)
        except (OSError, ValueError):
            seals = {}
        seals = fn(seals)
        os.makedirs(os.path.dirname(os.path.abspath(self.path)), exist_ok=True)
        with open(self.path, "w", encoding="utf-8") as f:
            json.dump(seals, f, ensure_ascii=False, indent=2, sort_keys=True)
        return seals

    def load(self):
        try:
            with open(self.path, encoding="utf-8") as f:
                return json.load(f)
        except (OSError, ValueError):
            return {}


class GhStore:
    """idea-scout/state/agent-seals.json'u gh ile okur/yazar (bilgisayar koşucusu için). Çakışırsa yeniden dener."""

    def __init__(self, scout_repo, path="state/agent-seals.json", runner=None):
        self.repo, self.path = scout_repo, path
        self.run = runner or (lambda c: subprocess.run(c, text=True, capture_output=True))

    def _read(self):
        r = self.run(["gh", "api", f"repos/{self.repo}/contents/{self.path}"])
        if r.returncode:
            if "404" in (r.stderr + r.stdout):
                return {}, None
            raise RuntimeError("mühür dosyası okunamadı: " + r.stderr.strip()[:200])
        meta = json.loads(r.stdout)
        return json.loads(base64.b64decode(meta["content"]).decode("utf-8") or "{}"), meta["sha"]

    def load(self):
        return self._read()[0]

    def update(self, fn):
        for _ in range(5):
            seals, sha = self._read()
            new = fn(json.loads(json.dumps(seals)))
            if new == seals:
                return new
            text = json.dumps(new, ensure_ascii=False, indent=2, sort_keys=True)
            cmd = ["gh", "api", "-X", "PUT", f"repos/{self.repo}/contents/{self.path}",
                   "-f", "message=seal: ajan dosyası mührü", "-f", "content=" + base64.b64encode(text.encode()).decode()]
            if sha:
                cmd += ["-f", "sha=" + sha]
            if self.run(cmd).returncode == 0:
                return new
            time.sleep(2)
        raise RuntimeError("mühür dosyası yazılamadı")


# ---------- ana işlemler ----------

def check_job(store, repo, target, question_file="", summary_file="", answer="", approve=False):
    """İş başlamadan önce çağrılır. Döner: {'proceed': bool, 'reason': str, 'before': {dosya: sha}, 'question': str}.
    approve=True: önceki soru bir mühür sorusuydu ve Emir cevap verdi (is_yes ise mühür yenilenir)."""
    cur = digest_tree(target)
    res = {"proceed": True, "reason": "ok", "before": cur, "question": ""}
    state = {}

    def apply(seals):
        entry = seals.get(repo)
        if entry is None:
            seals[repo] = {"files": cur, "approved_at": now()}
            state["reason"] = "first"
            return seals
        diffs, accepted = compare(entry, cur)
        state["diffs"] = diffs
        if not diffs:
            if accepted:  # ajanın kendi, birleşmiş değişikliği: mührü yenile
                entry["files"], entry["approved_at"] = cur, now()
                entry["pending"] = {f: h for f, h in entry.get("pending", {}).items() if f not in accepted}
                state["reason"] = "pending-accepted"
            return seals
        if approve and is_yes(answer):
            entry["files"], entry["approved_at"], entry["pending"] = cur, now(), {}
            state["reason"] = "renewed"
            state["diffs"] = {}
        return seals

    store.update(apply)
    res["reason"] = state.get("reason", "ok")
    diffs = state.get("diffs") or {}
    if diffs:
        res["proceed"], res["reason"] = False, "changed"
        if answer:  # devam işi: ikinci soru sorulmaz (iş başına en fazla bir soru)
            text = ("İş başlamadı: ajan dosyaları onaylanan hâlden farklı ve mühür yenilenmedi (" +
                    ", ".join(list(diffs)[:4]) + "). Dosyaları kontrol edip işi yeniden başlat.")
        else:
            res["question"] = build_question(repo, diffs, target)
            text = "İşe başlamadım: ajan dosyaları (" + ", ".join(list(diffs)[:4]) + ") onayladığın hâlden farklı, sana bir sorum var."
            if question_file:
                with open(question_file, "w", encoding="utf-8") as f:
                    f.write(res["question"])
        if summary_file:
            with open(summary_file, "w", encoding="utf-8") as f:
                f.write(text)
    return res


def finish_job(store, repo, target, before):
    """İş bitince çağrılır: ajanın kendi yazdığı ajan dosyası değişikliklerini 'beklenen' diye mühre işler.
    Birleşince (aynı hâl repoda görülünce) sorusuz kabul edilir."""
    after = digest_tree(target)
    changed = {f: (after.get(f) or "-") for f in set(before) | set(after) if before.get(f) != after.get(f)}
    if not changed:
        return []

    def apply(seals):
        entry = seals.get(repo)
        if entry is None:
            return seals
        pend = entry.setdefault("pending", {})
        for f, h in changed.items():
            pend[f] = (pend.get(f, []) + [h])[-PENDING_CAP:]
        return seals

    store.update(apply)
    return sorted(changed)


def parent_question(jobs_file, pid):
    try:
        with open(jobs_file, encoding="utf-8") as f:
            jobs = json.load(f)
    except (OSError, ValueError):
        return ""
    job = next((j for j in reversed(jobs) if j.get("id") == pid), None) or {}
    return job.get("question", "")


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = ap.add_subparsers(dest="cmd", required=True)
    c = sub.add_parser("check", help="iş başlamadan önce; fark varsa çıkış kodu 3")
    f = sub.add_parser("finish", help="iş bitince; ajanın kendi değişikliklerini mühre işler")
    for p in (c, f):
        p.add_argument("--seals", required=True, help="agent-seals.json yolu")
        p.add_argument("--repo", required=True)
        p.add_argument("--target", required=True)
        p.add_argument("--before-file", required=True, help="check'in yazdığı/finish'in okuduğu özet dosyası")
    c.add_argument("--question-file", default="")
    c.add_argument("--summary-file", default="")
    c.add_argument("--answer", default="")
    c.add_argument("--parent-id", default="")
    c.add_argument("--jobs-file", default="")
    a = ap.parse_args(argv)
    store = FileStore(a.seals)
    if a.cmd == "check":
        approve = bool(a.parent_id) and is_seal_question(parent_question(a.jobs_file, a.parent_id))
        r = check_job(store, a.repo, a.target, a.question_file, a.summary_file, a.answer, approve)
        with open(a.before_file, "w", encoding="utf-8") as fh:
            json.dump(r["before"], fh)
        print(f"ajan dosyası mührü: {r['reason']}")
        return 0 if r["proceed"] else EXIT_STOPPED
    with open(a.before_file, encoding="utf-8") as fh:
        before = json.load(fh)
    print("mühre işlenen dosyalar:", ", ".join(finish_job(store, a.repo, a.target, before)) or "yok")
    return 0


if __name__ == "__main__":
    sys.exit(main())
