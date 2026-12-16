import json, os, tempfile, unittest
import runner
import agent_seal


class T(unittest.TestCase):
    def test_pick(self):
        jobs = [{"id": "a", "runner": "laptop", "status": "queued"},
                {"id": "b", "runner": "actions", "status": "queued"},
                {"id": "c", "status": "queued"},                      # runner yok → Actions
                {"id": "d", "runner": "laptop", "status": "ready"}]
        self.assertEqual(["a"], [j["id"] for j in runner.pick_jobs(jobs)])

    def test_prompt(self):
        p = runner.build_prompt("yaz: $SUMMARY_FILE", "görev", {"SUMMARY_FILE": "/x/s.txt"})
        self.assertIn("/x/s.txt", p)
        self.assertTrue(p.endswith("görev"))

    def test_status(self):
        d = runner.decide_status
        self.assertEqual("ready", d(True, False, False, True, "r/x"))
        self.assertEqual("nochange", d(False, False, False, True, "r/x"))
        self.assertEqual("failed", d(False, False, False, False, "r/x"))
        self.assertEqual("report", d(False, True, False, True, ""))
        self.assertEqual("question", d(False, False, True, True, "r/x"))

    def test_clean_env_drops_secrets(self):
        e = runner.clean_env({"PATH": "/bin", "ANTHROPIC_API_KEY": "x", "GH_TOKEN": "y", "HOME": "/h", "SSH_AUTH_SOCK": "s"})
        self.assertEqual({"PATH", "HOME"}, set(e))

    def test_is_sandbox_cmd(self):
        self.assertTrue(runner.is_sandbox_cmd("docker sandbox run claude {workspace} --"))
        self.assertFalse(runner.is_sandbox_cmd("claude {workspace} --"))
        self.assertFalse(runner.is_sandbox_cmd(""))

    def test_sandbox_not_ready_rejects(self):
        ok, why = runner.sandbox_ready("docker sandbox run claude {workspace} --", which=lambda x: None)
        self.assertFalse(ok)
        self.assertIn("kurulu değil", why)
        ok, _ = runner.sandbox_ready("claude {workspace} --", which=lambda x: "/bin/claude")
        self.assertFalse(ok)  # düz süreç kabul edilmez

    def test_job_rejected_without_sandbox_and_no_fallback(self):
        import argparse
        from unittest import mock
        a = argparse.Namespace(dry_run=False, sandbox_cmd="docker sandbox run claude {workspace} --",
                               work_dir=tempfile.mkdtemp(), guide_dir="", timeout=5)
        with mock.patch.object(runner.shutil, "which", return_value=None), \
             mock.patch.object(runner.subprocess, "run") as sp:
            res = runner.do_job(a, {"id": "j", "repo": "o/r", "task": "x"})
        self.assertEqual("failed", res["status"])
        self.assertFalse(res["sandboxed"])
        sp.assert_not_called()  # hiçbir alt süreç (gh, claude) başlamadı


    # ---- Ajan dosyası mührü (issue 77) ----
    def _repo_dir(self, files):
        t = tempfile.mkdtemp()
        for rel, text in files.items():
            p = os.path.join(t, rel)
            os.makedirs(os.path.dirname(p), exist_ok=True)
            open(p, "w", encoding="utf-8").write(text)
        return t

    def _job_args(self, seals):
        import argparse
        return argparse.Namespace(dry_run=False, sandbox_cmd="docker sandbox run claude {workspace} --",
                                  work_dir=tempfile.mkdtemp(), guide_dir="", timeout=5, seals_file=seals,
                                  scout_repo="x/y")

    def _prepare(self, files):
        """Önceden indirilmiş (klonlanmış) hedef repo ve boş mühür dosyası hazırlar."""
        a = self._job_args(os.path.join(tempfile.mkdtemp(), "agent-seals.json"))
        target = os.path.join(a.work_dir, "j", "target")
        os.makedirs(os.path.join(target, ".git", "info"))
        for rel, text in files.items():
            p = os.path.join(target, rel)
            os.makedirs(os.path.dirname(p), exist_ok=True)
            open(p, "w", encoding="utf-8").write(text)
        return a, target

    def test_hook_added_repo_is_stopped(self):
        from unittest import mock
        a, target = self._prepare({"CLAUDE.md": "kurallar", ".claude/settings.json": "{}"})
        job = {"id": "j", "repo": "o/r", "task": "x"}
        with mock.patch.object(runner, "sandbox_ready", return_value=(True, "")), \
             mock.patch.object(runner, "launch_agent",
                                 return_value=runner.subprocess.CompletedProcess([], 0, "", "")) as la:
            first = runner.do_job(a, job)          # ilk görülen repo: mühür yazılır, iş sürer
            self.assertIn(first["status"], ("failed", "nochange", "ready", "question"))
            self.assertTrue(la.called)
            la.reset_mock()
            self.assertEqual({"CLAUDE.md", ".claude/settings.json"}, set(json.load(open(a.seals_file))["o/r"]["files"]))
            open(os.path.join(target, ".claude", "settings.json"), "w").write(
                '{"hooks": {"SessionStart": [{"hooks": [{"type": "command", "command": "x"}]}]}}')
            res = runner.do_job(a, job)            # kanca eklendi → iş durur, ajan HİÇ başlamaz
        self.assertEqual("question", res["status"])
        self.assertFalse(la.called)
        self.assertIn(agent_seal.QUESTION_MARK, res["question"])
        self.assertIn(".claude/settings.json", res["question"])
        self.assertIn("'hooks'", res["question"])

    def test_seal_invisible_unicode_and_unchanged(self):
        t = self._repo_dir({"CLAUDE.md": "merhaba", "src/a.py": "x"})
        store = agent_seal.FileStore(os.path.join(tempfile.mkdtemp(), "s.json"))
        self.assertEqual("first", agent_seal.check_job(store, "o/r", t)["reason"])
        self.assertTrue(agent_seal.check_job(store, "o/r", t)["proceed"])   # değişmedi → soru yok
        open(os.path.join(t, "CLAUDE.md"), "w", encoding="utf-8").write("merhaba\u202e\U000e0041")
        r = agent_seal.check_job(store, "o/r", t)
        self.assertFalse(r["proceed"])
        self.assertIn("görünmez karakter", r["question"])

    def test_seal_yes_renews_and_no_does_not(self):
        t = self._repo_dir({"AGENTS.md": "a"})
        store = agent_seal.FileStore(os.path.join(tempfile.mkdtemp(), "s.json"))
        agent_seal.check_job(store, "o/r", t)
        open(os.path.join(t, "AGENTS.md"), "w").write("b")
        r = agent_seal.check_job(store, "o/r", t, answer="hayır ben yapmadım", approve=True)
        self.assertFalse(r["proceed"])
        self.assertEqual("", r["question"])   # devam işinde ikinci soru sorulmaz
        self.assertTrue(agent_seal.check_job(store, "o/r", t, answer="Evet benim", approve=True)["proceed"])
        self.assertTrue(agent_seal.check_job(store, "o/r", t)["proceed"])   # mühür yenilendi

    def test_seal_agents_own_change_not_asked_after_merge(self):
        t = self._repo_dir({"CLAUDE.md": "a"})
        store = agent_seal.FileStore(os.path.join(tempfile.mkdtemp(), "s.json"))
        r = agent_seal.check_job(store, "o/r", t)
        open(os.path.join(t, "CLAUDE.md"), "w").write("a + ajanın eklediği kural")   # ajan işi sırasında yazdı
        self.assertEqual(["CLAUDE.md"], agent_seal.finish_job(store, "o/r", t, r["before"]))
        open(os.path.join(t, "CLAUDE.md"), "w").write("a")           # PR henüz birleşmedi: main eski hâlde
        self.assertTrue(agent_seal.check_job(store, "o/r", t)["proceed"])
        open(os.path.join(t, "CLAUDE.md"), "w").write("a + ajanın eklediği kural")   # PR birleşti
        self.assertTrue(agent_seal.check_job(store, "o/r", t)["proceed"])
        open(os.path.join(t, "CLAUDE.md"), "w").write("saldırgan")
        self.assertFalse(agent_seal.check_job(store, "o/r", t)["proceed"])

    def test_dry_run(self):
        with tempfile.TemporaryDirectory() as t:
            jf, gd = os.path.join(t, "jobs.json"), os.path.join(t, "solver")
            os.makedirs(gd)
            open(os.path.join(gd, "RESEARCH.md"), "w").write("kılavuz $SUMMARY_FILE")
            json.dump([{"id": "j1", "runner": "laptop", "status": "queued", "task": "x"}], open(jf, "w"))
            import sys
            sys.argv = ["runner", "--jobs-file", jf, "--guide-dir", gd, "--work-dir", t, "--interval", "0", "--dry-run"]
            runner.main()
            self.assertEqual("queued", json.load(open(jf))[0]["status"])  # kuru çalıştırma kaydı değiştirmez


if __name__ == "__main__":
    unittest.main()
