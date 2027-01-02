#!/usr/bin/env python3
"""Filo (ilk sürüm): aynı işi N ajana ver, her biri ayrı dalda çalışsın, en iyisini seç.

Seçim: testleri geçen ve değişikliği (eklenen+silinen satır) en küçük olan. Hepsi kalırsa kazanan yok.
Tek ajanlı akışa (idea-scout agent.yml, laptop-runner) dokunmaz. Yalnızca standart kütüphane + git + claude.
Kimlik: CLAUDE_CODE_OAUTH_TOKEN (Claude aboneliği). API anahtarı kullanılmaz. Ayrıntı: README.md
"""
import argparse, os, shlex, subprocess, sys, tempfile
from concurrent.futures import ThreadPoolExecutor


def run(cmd, cwd=None, env=None, shell=False):
    return subprocess.run(cmd, cwd=cwd, env=env, shell=shell, text=True, capture_output=True)


def child_env(environ):
    """Ajanlara giden ortam: API anahtarı çıkarılır ki abonelik belirteci kullanılsın (ücretli API'ye düşmesin)."""
    env = {k: v for k, v in environ.items() if k not in ("ANTHROPIC_API_KEY", "ANTHROPIC_AUTH_TOKEN")}
    # agent.yml ile aynı: yapıştırırken gelen boşluk/tırnak temizlenir
    env["CLAUDE_CODE_OAUTH_TOKEN"] = "".join(c for c in env.get("CLAUDE_CODE_OAUTH_TOKEN", "") if c not in " \t\r\n\"'")
    return env


def changed_lines(numstat):
    """`git diff --numstat` çıktısından eklenen+silinen satır sayısı (ikili dosya '-' sayılır 0)."""
    total = 0
    for line in numstat.splitlines():
        parts = line.split("\t")
        if len(parts) >= 2:
            total += sum(int(p) for p in parts[:2] if p.isdigit())
    return total


def pick_best(results):
    """Testi geçen ve gerçekten değişiklik yapan sonuçlardan en küçüğü; eşitlikte düşük numaralı ajan. Yoksa None."""
    ok = [r for r in results if r["tests_ok"] and r["lines"] > 0]
    return min(ok, key=lambda r: (r["lines"], r["agent"])) if ok else None


def summarize(results, best):
    rows = [f"Ajan {r['agent']}: {'testler geçti' if r['tests_ok'] else 'test geçmedi/çalışmadı'}, "
            f"{r['lines']} satır, dal {r['branch']}" for r in results]
    head = (f"Seçilen: ajan {best['agent']} ({best['branch']}), {best['lines']} satırlık değişiklik."
            if best else "Hiçbir ajan testleri geçen bir değişiklik üretemedi; seçilen yok.")
    return head + "\n" + "\n".join(rows)


def agent_job(a, base, task, workdir, test_cmd, max_turns, env, tag):
    branch = f"fleet/{tag}-{a}"
    wt = os.path.join(workdir, f"agent-{a}")
    res = {"agent": a, "branch": branch, "lines": 0, "tests_ok": False, "claude_ok": False}
    g = run(["git", "worktree", "add", "-q", "-b", branch, wt, base], cwd=args_repo)
    if g.returncode:
        res["error"] = g.stderr.strip()[:200]
        return res
    c = run(["claude", "-p", task, "--dangerously-skip-permissions", "--max-turns", str(max_turns),
             "--output-format", "text"], cwd=wt, env=env)
    res["claude_ok"] = c.returncode == 0
    run(["git", "add", "-A"], cwd=wt)
    run(["git", "commit", "-q", "-m", f"Filo ajan {a}: {task[:60]}"], cwd=wt)  # değişiklik yoksa commit olmaz
    res["lines"] = changed_lines(run(["git", "diff", "--numstat", f"{base}..HEAD"], cwd=wt).stdout)
    res["tests_ok"] = res["claude_ok"] and run(test_cmd, cwd=wt, shell=True).returncode == 0
    return res


args_repo = "."


def main(argv=None):
    global args_repo
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("task", help="ajanlara verilecek iş (Türkçe/ayrıntılı)")
    ap.add_argument("--repo-dir", default=".", help="git deposu (varsayılan: bulunulan klasör)")
    ap.add_argument("--agents", type=int, default=int(os.environ.get("FLEET_AGENTS", "2")),
                    help="ajan sayısı (varsayılan 2; FLEET_AGENTS ile de verilebilir)")
    ap.add_argument("--test-cmd", required=True, help="her dalda çalışacak test komutu, ör. './gradlew :app:testDebugUnitTest'")
    ap.add_argument("--base", default="HEAD", help="ajanların çıkış noktası (dal/commit)")
    ap.add_argument("--max-turns", type=int, default=120)
    ap.add_argument("--push", action="store_true", help="dalları origin'e it (PR açmaz)")
    a = ap.parse_args(argv)
    if a.agents < 1:
        sys.exit("--agents en az 1 olmalı")
    env = child_env(os.environ)
    if not env["CLAUDE_CODE_OAUTH_TOKEN"]:
        sys.exit("CLAUDE_CODE_OAUTH_TOKEN yok ('claude setup-token' ile alınır). API anahtarı kullanılmaz.")
    args_repo = os.path.abspath(a.repo_dir)
    base = run(["git", "rev-parse", a.base], cwd=args_repo).stdout.strip()
    if not base:
        sys.exit("başlangıç noktası bulunamadı: " + a.base)
    tag = base[:7] + "-" + str(os.getpid())
    with tempfile.TemporaryDirectory(prefix="filo-") as wd:
        with ThreadPoolExecutor(max_workers=a.agents) as ex:
            futs = [ex.submit(agent_job, i, base, a.task, wd, a.test_cmd, a.max_turns, env, tag)
                    for i in range(1, a.agents + 1)]
            results = [f.result() for f in futs]
        for r in results:  # geçici klasör silinmeden worktree kaydını temizle; dallar kalır
            run(["git", "worktree", "remove", "--force", os.path.join(wd, f"agent-{r['agent']}")], cwd=args_repo)
    best = pick_best(results)
    if a.push:
        for r in results:
            run(["git", "push", "-q", "origin", r["branch"]], cwd=args_repo)
    print(summarize(results, best))
    return 0 if best else 1


if __name__ == "__main__":
    sys.exit(main())
