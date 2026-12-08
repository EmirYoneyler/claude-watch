import json, os, tempfile, unittest
import runner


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
