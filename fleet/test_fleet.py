import os, subprocess, tempfile, unittest
import fleet


class T(unittest.TestCase):
    def test_lines(self):
        self.assertEqual(7, fleet.changed_lines("3\t1\ta.kt\n-\t-\tb.png\n2\t1\tc.kt\n"))

    def test_pick(self):
        r = lambda a, l, ok: {"agent": a, "lines": l, "tests_ok": ok, "branch": f"b{a}"}
        self.assertEqual(2, fleet.pick_best([r(1, 50, True), r(2, 10, True), r(3, 5, False)])["agent"])
        self.assertEqual(1, fleet.pick_best([r(1, 10, True), r(2, 10, True)])["agent"])  # eşitlik: düşük numara
        self.assertIsNone(fleet.pick_best([r(1, 0, True), r(2, 5, False)]))  # değişiklik yok / test kalmış

    def test_env_drops_api_key(self):
        e = fleet.child_env({"ANTHROPIC_API_KEY": "k", "CLAUDE_CODE_OAUTH_TOKEN": ' tok\n"', "X": "1"})
        self.assertNotIn("ANTHROPIC_API_KEY", e)
        self.assertEqual("tok", e["CLAUDE_CODE_OAUTH_TOKEN"])

    def test_end_to_end_with_fake_claude(self):
        """Sahte 'claude' ile: ajan 1 büyük, ajan 2 küçük değişiklik yapar → ajan 2 seçilir."""
        with tempfile.TemporaryDirectory() as t:
            repo, bin_ = os.path.join(t, "repo"), os.path.join(t, "bin")
            os.makedirs(repo); os.makedirs(bin_)
            g = lambda *c: subprocess.run(["git", *c], cwd=repo, check=True, capture_output=True)
            g("init", "-q", "-b", "main"); g("config", "user.email", "t@t"); g("config", "user.name", "t")
            open(os.path.join(repo, "a.txt"), "w").write("x\n"); g("add", "-A"); g("commit", "-q", "-m", "i")
            fake = os.path.join(bin_, "claude")
            # çalışma klasörü adına göre farklı boyutta dosya yazar
            open(fake, "w").write('#!/bin/sh\nn=1; case "$PWD" in *agent-2) n=1;; *) n=30;; esac\nseq $n > out.txt\n')
            os.chmod(fake, 0o755)
            os.environ["PATH"] = bin_ + os.pathsep + os.environ["PATH"]
            os.environ["CLAUDE_CODE_OAUTH_TOKEN"] = "tok"
            os.environ.pop("ANTHROPIC_API_KEY", None)
            import io, contextlib
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                code = fleet.main(["iş", "--repo-dir", repo, "--test-cmd", "test -f out.txt"])
            self.assertEqual(0, code)
            self.assertIn("Seçilen: ajan 2", buf.getvalue())


if __name__ == "__main__":
    unittest.main()
