"""Regression tests for the reviewed context boundary in the conflict audit."""
import contextlib
import csv
import importlib.util
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch


HERE = Path(__file__).resolve().parent
SPEC = importlib.util.spec_from_file_location("conflict_audit", HERE / "find_conflicts.v1.2.py")
audit = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(audit)

IDS = {"TM-0160", "TM-0166", "PM-0004", "PM-0023", "PM-0031", "PM-0244",
       "HARD-016", "HARD-055", "HARD-056"}
KEYWORDS = {"delta hoodie", "summit shirt", "pioneer t shirt"}
JSON_FILES = ("amazon-us-pod-400.v4.jsonl", "amazon-us-pod-300-precision.v4.jsonl",
              "amazon-us-pod-hard-150.v1.1.jsonl")
CSV_FILE = "keyword-research-export-400.v1.2.csv"


class ConflictAuditContextTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.data = Path(self.temp.name)
        self.output = self.data / "output"
        self.output.mkdir()
        self.records = {}
        for name in JSON_FILES:
            self.records[name] = [json.loads(line) for line in (HERE / name).read_text(encoding="utf-8").splitlines()
                                  if json.loads(line).get("id") in IDS]
        with (HERE / CSV_FILE).open(encoding="utf-8", newline="") as source:
            reader = csv.DictReader(source)
            self.csv_fields = reader.fieldnames
            self.records[CSV_FILE] = [row for row in reader if row["keyword"] in KEYWORDS]

    def run_audit(self):
        for name in JSON_FILES:
            (self.data / name).write_text("".join(json.dumps(row, ensure_ascii=False) + "\n"
                                                  for row in self.records[name]), encoding="utf-8")
        with (self.data / CSV_FILE).open("w", encoding="utf-8", newline="") as destination:
            writer = csv.DictWriter(destination, fieldnames=self.csv_fields)
            writer.writeheader()
            writer.writerows(self.records[CSV_FILE])
        with patch.object(sys, "argv", ["audit", "--data-dir", str(self.data), "--out-dir", str(self.output)]):
            with contextlib.redirect_stdout(io.StringIO()):
                self.exit_code = audit.main()
        with (self.output / "conflicts.csv").open(encoding="utf-8", newline="") as report:
            return list(csv.DictReader(report))

    def row(self, record_id):
        return next(row for name in JSON_FILES for row in self.records[name] if row["id"] == record_id)

    def test_reviewed_different_contexts_have_no_false_conflicts(self):
        self.assertEqual([], self.run_audit())
        self.assertEqual(0, self.exit_code)
        self.assertIn("Verified context distinctions: 7", (self.output / "summary.md").read_text(encoding="utf-8"))

    def test_same_context_label_disagreement_is_detected(self):
        self.row("PM-0244")["expected_level"] = audit.ON
        conflicts = self.run_audit()
        self.assertEqual(1, self.exit_code)
        self.assertTrue(any(c["conflict_type"] == "cross_dataset" and
                            {c["id_a"], c["id_b"]} == {"TM-0166", "PM-0244"} for c in conflicts))

    def test_unclassified_context_cannot_suppress_disagreement(self):
        new = dict(self.row("PM-0244"), id="PM-NEW", title="Champion T-Shirt")
        new["expected_level"] = audit.ON
        self.records["amazon-us-pod-300-precision.v4.jsonl"].append(new)
        conflicts = self.run_audit()
        self.assertEqual(1, self.exit_code)
        self.assertTrue(any(c["conflict_type"] == "cross_dataset" and "PM-NEW" in
                            (c["id_a"], c["id_b"]) for c in conflicts))

    def test_guideline_violation_still_detected(self):
        new = dict(self.row("PM-0244"), id="PM-BE-KIND", title="Be Kind T-Shirt",
                   mark_text="Be Kind", expected_level=audit.NEN)
        self.records["amazon-us-pod-300-precision.v4.jsonl"].append(new)
        conflicts = self.run_audit()
        self.assertEqual(1, self.exit_code)
        self.assertTrue(any(c["conflict_type"] == "common_phrase_be_kind" and
                            c["id_a"] == "PM-BE-KIND" for c in conflicts))

    def test_changed_record_invalidates_review(self):
        self.row("TM-0160")["title"] = "Apple Logo Style T-Shirt"
        conflicts = self.run_audit()
        self.assertEqual(1, self.exit_code)
        self.assertTrue(any(c["conflict_type"] == "stale_context_review" and
                            c["id_a"] == "TM-0160" for c in conflicts))
        self.assertTrue(any(c["conflict_type"] == "cross_dataset" and
                            {c["id_a"], c["id_b"]} == {"TM-0160", "HARD-016"} for c in conflicts))

    def test_changed_label_cannot_inherit_review(self):
        self.row("TM-0160")["expected_level"] = audit.NEN
        conflicts = self.run_audit()
        self.assertEqual(1, self.exit_code)
        self.assertTrue(any(c["conflict_type"] == "stale_context_review" and
                            c["id_a"] == "TM-0160" for c in conflicts))


if __name__ == "__main__":
    unittest.main()
