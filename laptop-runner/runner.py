#!/usr/bin/env python3
"""Bilgisayar koşucusu (en küçük hâl) — issue 68, Yön 1.

idea-scout'taki inbox/jobs.json'u okur; `runner: "laptop"` ve `status: "queued"` olan işleri
Docker Sandbox içinde Claude Code ile çalıştırır. `runner` yoksa ya da "actions" ise işe DOKUNMAZ:
o iş mevcut GitHub Actions akışında (agent.yml) olduğu gibi çalışır.

Yalnızca standart kütüphane + `gh` ve `docker` komutları. Ayrıntı: README.md
"""
import argparse, base64, json, os, shlex, shutil, subprocess, sys, time
from datetime import datetime, timedelta, timezone

import agent_seal  # ajan dosyası mührü (issue 77)

OUT_DIR_NAME = ".runner-out"  # hedef repo içinde; git'e girmez (.git/info/exclude)
# DOĞRULANMADI: Docker Sandbox komut biçimi. Gerekirse --sandbox-cmd ile değiştir.
DEFAULT_SANDBOX_CMD = "docker sandbox run claude {workspace} --"


# Kutuya (ve kutuyu başlatan sürece) geçmesine izin verilmeyen ortam değişkenleri: anahtarlar ana makinede kalır.
SECRET_ENV_HINTS = ("TOKEN", "SECRET", "PASSWORD", "API_KEY", "ANTHROPIC", "GH_", "GITHUB_", "AWS_", "SSH_")


def clean_env(env):
    """Ortamdan anahtar/gizli bilgi taşıyanları çıkarır (kutuya ortam değişkeni olarak sızmasın)."""
    return {k: v for k, v in env.items() if not any(h in k.upper() for h in SECRET_ENV_HINTS)}


def is_sandbox_cmd(template):
    """Komut gerçekten bir sandbox komutu mu? Düz `claude ...` gibi bir şeye sessizce düşmeyi engeller."""
    parts = shlex.split(template)
    return bool(parts) and "sandbox" in [p.lower() for p in parts[:3]]


def sandbox_ready(template, which=None, runner=None):
    """Kutu kurulabilir mi? Değilse None değil (False, neden) döner; iş düz alt sürece DÜŞMEZ, reddedilir."""
    which = which or shutil.which
    runner = runner or (lambda c: subprocess.run(c, text=True, capture_output=True, timeout=30))
    if not is_sandbox_cmd(template):
        return False, "Kutu komutu bir sandbox komutu değil; düz çalıştırmaya izin verilmez."
    exe = shlex.split(template)[0]
    if not which(exe):
        return False, f"'{exe}' bulunamadı; Docker Sandbox kurulu değil."
    if exe == "docker":
        try:
            r = runner(["docker", "sandbox", "--help"])
        except (OSError, subprocess.SubprocessError):
            return False, "Docker Sandbox yanıt vermedi."
        if r.returncode:
            return False, "Docker Sandbox komutu çalışmıyor (Docker Desktop'ta Sandboxes açık mı?)."
    return True, ""


def launch_agent(args, target, claude_args):
    """Ajanı başlatan TEK yer. Her zaman kutu komutuyla, anahtarsız ortamla ve süre sınırıyla çalışır."""
    cmd = shlex.split(args.sandbox_cmd.format(workspace=target)) + claude_args
    try:
        return subprocess.run(cmd, text=True, capture_output=True, cwd=target,
                              env=clean_env(os.environ), timeout=args.timeout)
    except subprocess.TimeoutExpired as e:
        return subprocess.CompletedProcess(cmd, 124, "", f"Süre doldu ({args.timeout} sn); iş durduruldu. {e}")


def pick_jobs(jobs):
    """Bu koşucunun alacağı işler: runner=laptop ve status=queued."""
    return [j for j in jobs if isinstance(j, dict) and j.get("runner") == "laptop" and j.get("status") == "queued"]


def build_prompt(guide, task, out):
    """agent.yml'deki envsubst'ın karşılığı: kılavuzdaki $..._FILE değişkenlerini doldur, görevi ekle."""
    for key, path in out.items():
        guide = guide.replace("$" + key, path)
    return f"{guide}\n\n## Emir'in isteği\n{task}"


def decide_status(has_changes, has_report, has_question, claude_ok, repo):
    """agent.yml 'Sonucu paketle' adımındaki sıra: ready/report/question/nochange/failed."""
    status = "failed"
    if repo and has_changes:
        status = "ready"
    elif repo and claude_ok:
        status = "nochange"
    if has_report and not repo:
        status = "report"
    if has_question and status != "ready":
        status = "question"
    return status


def run(cmd, **kw):
    return subprocess.run(cmd, text=True, capture_output=True, **kw)


def read_jobs(args):
    if args.jobs_file:
        with open(args.jobs_file, encoding="utf-8") as f:
            return json.load(f), None
    r = run(["gh", "api", f"repos/{args.scout_repo}/contents/inbox/jobs.json"])
    if r.returncode:
        raise SystemExit("jobs.json okunamadı: " + r.stderr.strip())
    meta = json.loads(r.stdout)
    return json.loads(base64.b64decode(meta["content"]).decode("utf-8")), meta["sha"]


def write_job(args, job_id, fields):
    """Sonucu jobs.json'daki aynı kayda yazar (uzakta: contents API, çakışırsa yeniden dener)."""
    for _ in range(5):
        jobs, sha = read_jobs(args)
        for j in jobs:
            if j.get("id") == job_id:
                j.update(fields)
        text = json.dumps(jobs[-40:], ensure_ascii=False, indent=2)
        if args.jobs_file:
            with open(args.jobs_file, "w", encoding="utf-8") as f:
                f.write(text)
            return
        r = run(["gh", "api", "-X", "PUT", f"repos/{args.scout_repo}/contents/inbox/jobs.json",
                 "-f", f"message=job: {job_id} {fields.get('status', '')} (bilgisayar)",
                 "-f", "content=" + base64.b64encode(text.encode("utf-8")).decode(),
                 "-f", "sha=" + sha])
        if r.returncode == 0:
            return
        time.sleep(3)
    print("uyarı: sonuç jobs.json'a yazılamadı", file=sys.stderr)


def read(path):
    try:
        with open(path, encoding="utf-8") as f:
            return f.read().strip()
    except OSError:
        return ""


def seal_store(args):
    """Mühür dosyası idea-scout'ta (state/agent-seals.json); --seals-file verilirse yerel dosya (deneme için)."""
    if getattr(args, "seals_file", None):
        return agent_seal.FileStore(args.seals_file)
    return agent_seal.GhStore(args.scout_repo)


def do_job(args, job):
    jid, repo, issue = job["id"], job.get("repo", ""), job.get("issue")
    if not args.dry_run:
        ok_box, why = sandbox_ready(args.sandbox_cmd)
        if not ok_box:
            return {"status": "failed", "ran_on": "laptop", "sandboxed": False,
                    "summary": "İş reddedildi, kutu kurulamadı: " + why}
    work = os.path.join(args.work_dir, jid)
    target = os.path.join(work, "target")
    os.makedirs(work, exist_ok=True)
    if repo:
        if not os.path.isdir(target):
            r = run(["gh", "repo", "clone", repo, target])
            if r.returncode:
                return {"status": "failed", "summary": "Bilgisayarda repo indirilemedi: " + r.stderr.strip()[:200]}
    else:  # araştırma işi: boş klasörde çalış
        os.makedirs(target, exist_ok=True)
    out = os.path.join(target, OUT_DIR_NAME)
    os.makedirs(out, exist_ok=True)
    if repo:
        with open(os.path.join(target, ".git", "info", "exclude"), "a") as f:
            f.write(OUT_DIR_NAME + "/\n")
    paths = {"PR_BODY_FILE": f"{out}/pr_body.md", "SUMMARY_FILE": f"{out}/summary.txt",
             "REPORT_FILE": f"{out}/report.md", "QUESTION_FILE": f"{out}/question.txt"}
    guide = read(os.path.join(args.guide_dir, "RESEARCH.md" if not repo else "PROMPT.md"))
    task = job.get("task", "")
    if issue and repo:
        r = run(["gh", "issue", "view", str(issue), "--repo", repo, "--json", "title,body,number",
                 "--jq", '"## Issue #\\(.number): \\(.title)\\n\\n\\(.body)"'])
        task += "\n\n" + r.stdout
    # Ajan dosyası mührü (issue 77): CLAUDE.md/.claude/.mcp.json... onaylanan hâlden farklıysa iş BAŞLAMAZ.
    before = {}
    if repo and not args.dry_run:
        store = seal_store(args)
        try:
            seal = agent_seal.check_job(store, repo, target, summary_file=paths["SUMMARY_FILE"])
        except (RuntimeError, OSError, ValueError) as e:
            return {"status": "failed", "summary": "Ajan dosyası mührü okunamadı, iş başlatılmadı: " + str(e)[:200]}
        if not seal["proceed"]:
            return {"status": "question", "ran_on": "laptop", "sandboxed": True, "question": seal["question"],
                    "summary": read(paths["SUMMARY_FILE"]) or "Ajan dosyaları değişmiş; iş başlamadı.",
                    "finished_at": datetime.now(timezone(timedelta(hours=3))).isoformat(timespec="seconds")}
        before = seal["before"]
    prompt = build_prompt(guide, task, paths)
    # Sandbox komutu (varsayılan: `docker sandbox run claude ... --`) claude'u kendisi başlatır; yalnızca argümanlar eklenir.
    claude = ["-p", prompt, "--dangerously-skip-permissions", "--max-turns", "120", "--output-format", "text"]
    if args.dry_run:
        cmd = shlex.split(args.sandbox_cmd.format(workspace=target)) + claude
        print("[kuru çalıştırma]", " ".join(shlex.quote(c[:60]) for c in cmd))
        return None
    r = launch_agent(args, target, claude)
    log = r.stdout + r.stderr
    if repo:  # ajanın kendi yazdığı ajan dosyası değişikliği mühre işlenir (birleşince sorusuz kabul edilir)
        try:
            agent_seal.finish_job(seal_store(args), repo, target, before)
        except (RuntimeError, OSError, ValueError) as e:
            print("uyarı: ajan dosyası mührüne işlenemedi:", e, file=sys.stderr)
    with open(os.path.join(out, "claude.log"), "w", encoding="utf-8") as f:
        f.write(log)
    ok = r.returncode == 0
    url, pr_number = "", None
    changes = bool(repo) and bool(run(["git", "status", "--porcelain"], cwd=target).stdout.strip())
    if changes:
        br = f"claude/issue-{issue}" if issue else f"claude/task-{jid}"
        for c in (["checkout", "-B", br], ["add", "-A"],
                  ["commit", "-q", "-m", job.get("title") or "Claude görevi", "-m", "Co-Authored-By: Claude <noreply@anthropic.com>"],
                  ["push", "-q", "-f", "origin", br]):
            g = run(["git"] + c, cwd=target)
            if g.returncode:
                return {"status": "failed", "summary": f"git {c[0]} başarısız: {g.stderr.strip()[:200]}"}
        body = os.path.join(out, "pr_body.md")
        if not read(body):
            with open(body, "w", encoding="utf-8") as f:
                f.write(task)
        p = run(["gh", "pr", "create", "--repo", repo, "--head", br, "--title", job.get("title") or br, "--body-file", body],
                cwd=target)
        url = p.stdout.strip().splitlines()[-1] if p.returncode == 0 and p.stdout.strip() else ""
        if url.rsplit("/", 1)[-1].isdigit():
            pr_number = int(url.rsplit("/", 1)[-1])
    report = read(paths["REPORT_FILE"])
    status = decide_status(changes, bool(report), bool(read(paths["QUESTION_FILE"])), ok, repo)
    res = {"status": status, "pr_url": url, "pr_number": pr_number, "ran_on": "laptop", "sandboxed": True,
           "summary": "(Kutuda çalıştı) " + read(paths["SUMMARY_FILE"]) if read(paths["SUMMARY_FILE"]) else
           "(Kutuda çalıştı) " + ("İş bilgisayarda tamamlandı." if ok else "İş bilgisayarda hata verdi."),
           "question": read(paths["QUESTION_FILE"]) if status == "question" else "",
           "finished_at": datetime.now(timezone(timedelta(hours=3))).isoformat(timespec="seconds")}
    if report:
        res["report_text"] = report[:4000]  # Şimdilik rapor reports/ altına commit'lenmiyor (bkz. README)
    return res


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--scout-repo", default="EmirYoneyler/idea-scout")
    ap.add_argument("--jobs-file", help="jobs.json yerel kopyası (denemek için); verilmezse gh ile okunur")
    ap.add_argument("--seals-file", help="agent-seals.json yerel kopyası (denemek için); verilmezse idea-scout'tan gh ile")
    ap.add_argument("--guide-dir", required=True, help="idea-scout'un solver/ klasörü (PROMPT.md, RESEARCH.md)")
    ap.add_argument("--work-dir", default=os.path.expanduser("~/.claude-runner"))
    ap.add_argument("--sandbox-cmd", default=DEFAULT_SANDBOX_CMD, help="{workspace} yer tutucusu kullanılır")
    ap.add_argument("--timeout", type=int, default=3600, help="bir işin en uzun süresi (saniye)")
    ap.add_argument("--interval", type=int, default=60, help="saniye; 0 = bir kez bak ve çık")
    ap.add_argument("--dry-run", action="store_true", help="işi çalıştırma, komutu yazdır")
    args = ap.parse_args()
    while True:
        jobs, _ = read_jobs(args)
        for job in pick_jobs(jobs):
            print("iş:", job["id"], job.get("title", ""))
            if not args.dry_run:
                write_job(args, job["id"], {"status": "running", "ran_on": "laptop"})
            res = do_job(args, job)
            if res:
                write_job(args, job["id"], res)
                print("  →", res["status"])
        if args.interval <= 0:
            return
        time.sleep(args.interval)


if __name__ == "__main__":
    main()
