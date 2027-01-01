import importlib.util
import os
import subprocess
import tempfile
import unittest
from pathlib import Path


SPEC = importlib.util.spec_from_file_location("ai_eval", Path(__file__).with_name("ai-eval.py"))
AI_EVAL = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(AI_EVAL)


def commit_all(root):
    for command in (["init", "-q"], ["add", "-A"], ["commit", "-qm", "fixture"]):
        subprocess.run(["git", "-C", str(root), "-c", "user.name=t", "-c", "user.email=t@example.com",
                        "-c", "commit.gpgsign=false", *command], check=True)


class AiEvalTest(unittest.TestCase):
    def test_a_failed_skipped_or_missing_report_never_passes_and_a_pending_test_is_not_present(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = root / "api/src/test/java/x/FixtureTest.java"
            source.parent.mkdir(parents=True)
            source.write_text(
                "class FixtureTest {\n"
                "    @Test\n    void passes() {}\n\n"
                "    @ParameterizedTest\n    void fails(String s) {}\n\n"
                "    @Test\n    void skipped() {}\n\n"
                "    @Test\n    void unrun() {}\n}\n", encoding="utf-8")
            (root / ".gitignore").write_text("target/\n", encoding="utf-8")
            commit_all(root)
            report = root / "api/target/surefire-reports/TEST-x.FixtureTest.xml"
            report.parent.mkdir(parents=True)
            report.write_text(
                '<testsuite><testcase classname="x.FixtureTest" name="passes"/>'
                '<testcase classname="x.FixtureTest" name="fails(String)[1]"/>'
                '<testcase classname="x.FixtureTest" name="fails(String)[2]"><failure/></testcase>'
                '<testcase classname="x.FixtureTest" name="skipped"><skipped/></testcase></testsuite>', encoding="utf-8")
            later = {"T-1": ["LaterTest#later"]}
            manifest = {"datasetVersion": "t", "note": "", "tracks": [], "scenarios": [], "gates": [
                {"id": "ok", "tests": ["FixtureTest#passes"]},
                {"id": "open", "tests": ["FixtureTest#passes"], "pending": later},
                {"id": "blocked", "tests": ["FixtureTest#passes"], "blocked": ["no data"]},
                {"id": "failed", "tests": ["FixtureTest#passes", "FixtureTest#fails"]},
                {"id": "skipped", "tests": ["FixtureTest#skipped"]},
                {"id": "unrun", "tests": ["FixtureTest#unrun"]},
                {"id": "later", "pending": later}]}

            rows = {row["id"]: row for row in AI_EVAL.evaluate(manifest, root)["gates"]}

            self.assertEqual({"ok": "PASS", "open": "PARTIAL", "blocked": "PARTIAL", "failed": "FAIL", "skipped": "NOT_RUN",
                              "unrun": "NOT_RUN", "later": "NOT_PRESENT"}, {key: row["status"] for key, row in rows.items()})
            self.assertEqual(later, rows["open"]["notPresent"])

            kinds = [{"id": kind, "title": kind} for kind in ("offline", "failing", "real")]
            with_kinds = {"datasetVersion": "t", "note": "", "gates": [], "scenarios": [], "kinds": kinds, "tracks": [
                {"id": "held", "tests": ["FixtureTest#passes"], "kinds": ["offline"], "noGo": "do not enable"},
                {"id": "broken", "tests": ["FixtureTest#fails"], "kinds": ["failing"], "noGo": "do not enable"}]}
            evaluated = AI_EVAL.evaluate(with_kinds, root)
            self.assertEqual({"held": "NO-GO", "broken": "FAIL"}, {row["id"]: row["status"] for row in evaluated["tracks"]})
            # a kind no track names is BLOCKED, never a pass
            self.assertEqual({"offline": "PASS", "failing": "FAIL", "real": "BLOCKED"},
                             {row["id"]: row["status"] for row in evaluated["kinds"]})
            self.assertIn("| real | BLOCKED | 0/0 |  |", AI_EVAL.markdown(evaluated))

            # a report older than a changed source says nothing about it
            os.utime(report, (report.stat().st_atime, source.stat().st_mtime - 60))
            stale = {row["id"]: row for row in AI_EVAL.evaluate(manifest, root, AI_EVAL.newest_input(root))["gates"]}
            self.assertEqual("NOT_RUN", stale["ok"]["status"])

    def test_only_an_annotated_and_enabled_method_is_declared(self):
        with tempfile.TemporaryDirectory() as temp:
            source = Path(temp) / "T.java"
            source.write_text(
                "class T {\n"
                "    @ParameterizedTest\n    @ValueSource(strings = {\n            \"a/*b\"\n    })\n    void runs(String s) {}\n\n"
                "    void helper() {}\n\n"
                "    @Test\n    @Disabled\n    void off() {}\n\n"
                "    // @Test\n    // void commented() {}\n\n"
                "    /*\n    @Test\n    void blocked() {}\n    */\n}\n", encoding="utf-8")
            files = {"T": source}
            self.assertEqual(["runs"], [name for name in ("runs", "helper", "off", "commented", "blocked")
                                        if AI_EVAL.declared("T#" + name, files)])
            source.write_text("@Disabled\nclass T {\n    @Test\n    void runs() {}\n}\n", encoding="utf-8")
            self.assertFalse(AI_EVAL.declared("T#runs", files))

    def test_a_changed_or_deleted_file_makes_the_reports_old_and_an_output_of_the_build_does_not(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            names = ["api/src/test/java/x/FixtureTest.java", "eval/ai/manifest.json", "docs/adr/ADR-000.md",
                     "scripts/setup.sh", "pom.xml", ".mvn/jvm.config"]
            for name in names:
                (root / name).parent.mkdir(parents=True, exist_ok=True)
                (root / name).write_text("x", encoding="utf-8")
            (root / ".gitignore").write_text("generated.md\n", encoding="utf-8")
            commit_all(root)

            def age():
                for name in [*names, ".gitignore"]:
                    os.utime(root / name, (1000, 1000))

            for name in names:
                age()
                self.assertEqual(1000, AI_EVAL.newest_input(root))
                os.utime(root / name)
                self.assertGreater(AI_EVAL.newest_input(root), 1000, name)
            age()
            (root / "api/src/generated.md").write_text("x", encoding="utf-8")
            self.assertEqual(1000, AI_EVAL.newest_input(root))
            (root / "pom.xml").unlink()
            self.assertGreater(AI_EVAL.newest_input(root), 1000)


if __name__ == "__main__":
    unittest.main()
