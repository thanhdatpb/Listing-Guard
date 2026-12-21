import importlib.util
import json
import os
import tempfile
import unittest
from argparse import Namespace
from pathlib import Path


MODULE_PATH = Path(__file__).with_name("matching-pilot-eval.py")
SPEC = importlib.util.spec_from_file_location("matching_pilot_eval", MODULE_PATH)
PILOT = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PILOT)


class MatchingPilotEvalTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.source = self.root / "private-input.jsonl"
        self.scan_input = self.root / "scanner-input.jsonl"
        self.labels = self.root / "frozen-labels.jsonl"
        self.manifest = self.root / "freeze.json"
        self.predictions = self.root / "outcomes.jsonl"
        self.report = self.root / "aggregate.json"
        self.cases = []
        for index in range(6):
            self.cases.append({
                "case_id": f"anon-{index:03}",
                "product_type": "tshirt",
                "title": f"Synthetic title {index}",
                "bullets": [],
                "description": "",
                "brand": "",
                "search_terms": "",
                "design_text": "Invented design",
                "expected_level": "Cần sửa ngay" if index == 0 else "Ổn",
                "review_rationale_category": "official_brand_use" if index == 0 else "ordinary_use",
                "case_source_category": "manual_review",
                "second_reviewer_level": "Nên xem" if index == 0 else "Ổn",
            })
        self.source.write_text(
            "".join(json.dumps(case, ensure_ascii=False) + "\n" for case in self.cases),
            encoding="utf-8",
        )

    def tearDown(self):
        self.temp.cleanup()

    def prepare(self):
        PILOT.prepare(Namespace(
            input=self.source,
            scan_input=self.scan_input,
            labels=self.labels,
            manifest=self.manifest,
        ))

    def test_prepare_separates_labels_before_scanner_input(self):
        self.prepare()
        scan_rows = [json.loads(line) for line in self.scan_input.read_text(encoding="utf-8").splitlines()]
        labels = [json.loads(line) for line in self.labels.read_text(encoding="utf-8").splitlines()]
        manifest = json.loads(self.manifest.read_text(encoding="utf-8"))

        self.assertNotIn("expected_level", scan_rows[0])
        self.assertNotIn("review_rationale_category", scan_rows[0])
        self.assertEqual("Cần sửa ngay", labels[0]["expected_level"])
        self.assertEqual(6, manifest["caseCount"])
        self.assertEqual(PILOT.sha256(self.scan_input.read_bytes()), manifest["scanInputSha256"])
        self.assertEqual(PILOT.sha256(self.labels.read_bytes()), manifest["labelsSha256"])

    def test_unapproved_categories_are_collapsed_to_other(self):
        private_category = dict(
            self.cases[0],
            product_type="seller-project-731",
            review_rationale_category="private-campaign-731",
            case_source_category="customer-case-731",
        )
        self.source.write_text(json.dumps(private_category, ensure_ascii=False) + "\n", encoding="utf-8")
        self.prepare()

        scan_row = json.loads(self.scan_input.read_text(encoding="utf-8"))
        label = json.loads(self.labels.read_text(encoding="utf-8"))
        self.assertEqual("other", scan_row["product_type"])
        self.assertEqual("other", label["review_rationale_category"])
        self.assertEqual("other", label["case_source_category"])
        for secret_slug in ("seller-project-731", "private-campaign-731", "customer-case-731"):
            self.assertNotIn(secret_slug, self.scan_input.read_text(encoding="utf-8"))
            self.assertNotIn(secret_slug, self.labels.read_text(encoding="utf-8"))

    def test_report_contains_aggregate_metrics_only_and_flags_disagreement(self):
        self.prepare()
        predictions = [
            {"case_id": case["case_id"], "predicted_level": "Cần sửa ngay" if i == 0 else "Ổn"}
            for i, case in enumerate(self.cases)
        ]
        self.predictions.write_text(
            "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in predictions),
            encoding="utf-8",
        )
        PILOT.evaluate(Namespace(
            scan_input=self.scan_input,
            labels=self.labels,
            manifest=self.manifest,
            predictions=self.predictions,
            output=self.report,
        ))

        report_text = self.report.read_text(encoding="utf-8")
        report = json.loads(report_text)
        self.assertEqual("INTERNAL_PILOT_AGGREGATE", report["evaluationMode"])
        self.assertEqual(6, report["overall"]["sampleSize"])
        self.assertEqual([1, 0, 0, 0], report["overall"]["confusionMatrix"][0])
        self.assertEqual(1, report["overall"]["reviewerDisagreement"]["numerator"])
        self.assertEqual(6, report["overall"]["reviewerDisagreement"]["denominator"])
        self.assertFalse(report["populationPrevalenceEstimate"])
        self.assertNotIn("anon-000", report_text)
        self.assertNotIn("Synthetic title", report_text)
        self.assertNotIn("Invented design", report_text)
        self.assertNotIn("official_brand_use", report_text)

    def test_evaluate_rejects_labels_changed_after_freeze(self):
        self.prepare()
        self.labels.write_text(self.labels.read_text(encoding="utf-8").replace("Cần sửa ngay", "Ổn"),
                               encoding="utf-8")
        self.predictions.write_text(
            "".join(json.dumps({"case_id": case["case_id"], "predicted_level": "Ổn"}) + "\n"
                    for case in self.cases),
            encoding="utf-8",
        )
        with self.assertRaisesRegex(PILOT.PilotInputError, "labels changed after"):
            PILOT.evaluate(Namespace(
                scan_input=self.scan_input,
                labels=self.labels,
                manifest=self.manifest,
                predictions=self.predictions,
                output=self.report,
            ))
        self.assertFalse(self.report.exists())

    def test_evaluate_rejects_predictions_created_before_freeze(self):
        self.predictions.write_text(
            "".join(json.dumps({"case_id": case["case_id"], "predicted_level": "Ổn"}) + "\n"
                    for case in self.cases),
            encoding="utf-8",
        )
        old_time = self.predictions.stat().st_mtime - 60
        os.utime(self.predictions, (old_time, old_time))
        self.prepare()
        with self.assertRaisesRegex(PILOT.PilotInputError, "predates"):
            PILOT.evaluate(Namespace(
                scan_input=self.scan_input,
                labels=self.labels,
                manifest=self.manifest,
                predictions=self.predictions,
                output=self.report,
            ))
        self.assertFalse(self.report.exists())

    def test_prepare_rejects_free_form_notes_and_repository_paths(self):
        invalid = dict(self.cases[0], reviewer_notes="customer details")
        self.source.write_text(json.dumps(invalid, ensure_ascii=False) + "\n", encoding="utf-8")
        with self.assertRaisesRegex(PILOT.PilotInputError, "free-form notes"):
            self.prepare()

        with self.assertRaisesRegex(PILOT.PilotInputError, "outside the repository"):
            PILOT.ensure_external([MODULE_PATH])


if __name__ == "__main__":
    unittest.main()
