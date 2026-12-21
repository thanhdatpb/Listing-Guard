#!/usr/bin/env python3
"""Split blinded internal pilot inputs and write aggregate-only evaluation metrics."""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import math
import re
import sys
from collections import defaultdict
from pathlib import Path
from typing import Any


LEVELS = ("Cần sửa ngay", "Nên xem", "Ổn")
PREDICTIONS = (*LEVELS, "UNKNOWN")
MIN_CATEGORY_SIZE = 5
SCAN_FIELDS = ("title", "bullets", "description", "brand", "search_terms", "design_text")
INPUT_FIELDS = {
    "case_id",
    "product_type",
    *SCAN_FIELDS,
    "expected_level",
    "review_rationale_category",
    "case_source_category",
    "second_reviewer_level",
}
CATEGORY = re.compile(r"^[a-z0-9][a-z0-9_-]{0,47}$")
PRODUCT_TYPES = frozenset({"tshirt", "mug", "phone_case", "tote_bag", "hoodie", "poster", "sticker", "other"})
RATIONALES = frozenset({
    "official_brand_use", "confusing_similarity", "common_word_descriptive", "fan_merchandise",
    "lyric_or_quote", "original_design", "other",
})
CASE_SOURCES = frozenset({"manual_review", "support_escalation", "internal_qa", "synthetic_control", "other"})


class PilotInputError(ValueError):
    """An input is invalid; messages deliberately omit row values."""


def canonical_json(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def jsonl_bytes(rows: list[dict[str, Any]]) -> bytes:
    return "".join(canonical_json(row) + "\n" for row in rows).encode("utf-8")


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def load_jsonl(path: Path) -> tuple[bytes, list[dict[str, Any]]]:
    try:
        content = path.read_bytes()
        text = content.decode("utf-8")
    except (OSError, UnicodeDecodeError) as exc:
        raise PilotInputError(f"cannot read UTF-8 input: {path.name}") from exc
    rows = []
    for line_number, line in enumerate(text.splitlines(), start=1):
        if not line.strip():
            continue
        try:
            row = json.loads(line)
        except json.JSONDecodeError as exc:
            raise PilotInputError(f"invalid JSON at line {line_number}") from exc
        if not isinstance(row, dict):
            raise PilotInputError(f"each JSONL line must be an object (line {line_number})")
        rows.append(row)
    if not rows:
        raise PilotInputError("input must contain at least one case")
    return content, rows


def require_text(row: dict[str, Any], key: str, line_number: int, *, optional: bool = False) -> str:
    value = row.get(key, "")
    if optional and value is None:
        return ""
    if not isinstance(value, str) or (not optional and not value.strip()):
        raise PilotInputError(f"line {line_number}: {key} must be a non-empty string")
    return value


def validate_case_rows(rows: list[dict[str, Any]]) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    scan_rows: list[dict[str, Any]] = []
    label_rows: list[dict[str, Any]] = []
    seen: set[str] = set()
    for line_number, row in enumerate(rows, start=1):
        extras = set(row) - INPUT_FIELDS
        missing = INPUT_FIELDS - {"second_reviewer_level"} - set(row)
        if extras:
            raise PilotInputError(f"line {line_number}: unsupported fields; free-form notes are not accepted")
        if missing:
            raise PilotInputError(f"line {line_number}: required fields are missing")

        case_id = require_text(row, "case_id", line_number)
        if not re.fullmatch(r"[A-Za-z0-9_-]{1,64}", case_id):
            raise PilotInputError(f"line {line_number}: case_id must be an anonymous opaque identifier")
        if case_id in seen:
            raise PilotInputError(f"line {line_number}: duplicate case_id")
        seen.add(case_id)

        product_type = require_text(row, "product_type", line_number)
        if not CATEGORY.fullmatch(product_type):
            raise PilotInputError(f"line {line_number}: product_type must be a category slug")
        product_type = product_type if product_type in PRODUCT_TYPES else "other"
        title = require_text(row, "title", line_number)
        bullets = row.get("bullets", [])
        if not isinstance(bullets, list) or not all(isinstance(item, str) for item in bullets):
            raise PilotInputError(f"line {line_number}: bullets must be an array of strings")
        listing = {
            "title": title,
            "bullets": bullets,
            "description": require_text(row, "description", line_number, optional=True),
            "brand": require_text(row, "brand", line_number, optional=True),
            "search_terms": require_text(row, "search_terms", line_number, optional=True),
            "image_text": require_text(row, "design_text", line_number, optional=True),
        }
        expected = require_text(row, "expected_level", line_number)
        if expected not in LEVELS:
            raise PilotInputError(f"line {line_number}: expected_level is not a supported independent label")
        rationale = require_text(row, "review_rationale_category", line_number)
        source = require_text(row, "case_source_category", line_number)
        if not CATEGORY.fullmatch(rationale) or not CATEGORY.fullmatch(source):
            raise PilotInputError(f"line {line_number}: rationale and source must be category slugs")
        rationale = rationale if rationale in RATIONALES else "other"
        source = source if source in CASE_SOURCES else "other"
        second = row.get("second_reviewer_level")
        if second is not None and second not in LEVELS:
            raise PilotInputError(f"line {line_number}: second_reviewer_level is not a supported label")

        scan_rows.append({"case_id": case_id, "product_type": product_type, "listing": listing})
        labels = {
            "case_id": case_id,
            "expected_level": expected,
            "review_rationale_category": rationale,
            "case_source_category": source,
        }
        if second is not None:
            labels["second_reviewer_level"] = second
        label_rows.append(labels)
    return scan_rows, label_rows


def write_new_file(path: Path, content: bytes) -> None:
    if path.exists():
        raise PilotInputError(f"refusing to overwrite an existing output: {path.name}")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(content)


def ensure_external(paths: list[Path]) -> None:
    repository = Path(__file__).resolve().parents[1]
    for path in paths:
        try:
            path.resolve().relative_to(repository)
        except ValueError:
            continue
        raise PilotInputError("pilot inputs and outputs must be stored outside the repository checkout")


def prepare(args: argparse.Namespace) -> None:
    source_path = args.input.resolve()
    outputs = [args.scan_input.resolve(), args.labels.resolve(), args.manifest.resolve()]
    ensure_external([source_path, *outputs])
    if len(set(outputs)) != len(outputs) or source_path in outputs:
        raise PilotInputError("input and output paths must be distinct")
    if any(path.exists() for path in outputs):
        raise PilotInputError("refusing to overwrite an existing output")

    source_bytes, rows = load_jsonl(source_path)
    scan_rows, label_rows = validate_case_rows(rows)
    scan_bytes = jsonl_bytes(scan_rows)
    labels_bytes = jsonl_bytes(label_rows)
    manifest = {
        "protocolVersion": 1,
        "labelsFrozenAtUtc": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
        "caseCount": len(rows),
        "inputSha256": sha256(source_bytes),
        "scanInputSha256": sha256(scan_bytes),
        "labelsSha256": sha256(labels_bytes),
    }
    manifest_bytes = (json.dumps(manifest, indent=2, sort_keys=True) + "\n").encode("utf-8")
    write_new_file(args.scan_input, scan_bytes)
    write_new_file(args.labels, labels_bytes)
    write_new_file(args.manifest, manifest_bytes)
    print(f"Prepared {len(rows)} blinded cases; labels are frozen separately from scanner input.")


def wilson(successes: int, total: int) -> list[float] | None:
    if total < MIN_CATEGORY_SIZE:
        return None
    z = 1.959963984540054
    p = successes / total
    denominator = 1 + z * z / total
    center = (p + z * z / (2 * total)) / denominator
    margin = z * math.sqrt(p * (1 - p) / total + z * z / (4 * total * total)) / denominator
    return [round(max(0.0, center - margin), 6), round(min(1.0, center + margin), 6)]


def proportion(successes: int, total: int) -> dict[str, Any]:
    return {
        "numerator": successes,
        "denominator": total,
        "rate": round(successes / total, 6) if total else None,
        "wilson95": wilson(successes, total),
    }


def metrics(labels: list[dict[str, Any]], predictions: dict[str, str]) -> dict[str, Any]:
    matrix = [[0 for _ in PREDICTIONS] for _ in LEVELS]
    disagreements = 0
    double_reviewed = 0
    for label in labels:
        expected = label["expected_level"]
        predicted = predictions[label["case_id"]]
        matrix[LEVELS.index(expected)][PREDICTIONS.index(predicted)] += 1
        second = label.get("second_reviewer_level")
        if second is not None:
            double_reviewed += 1
            disagreements += second != expected

    fix_now_total = sum(matrix[0])
    ok_total = sum(matrix[2])
    fix_now_hits = matrix[0][0]
    predicted_fix_now = sum(matrix[row][0] for row in range(len(LEVELS)))
    ok_false_positives = matrix[2][0] + matrix[2][1]
    unknown = sum(matrix[row][3] for row in range(len(LEVELS)))
    return {
        "sampleSize": len(labels),
        "expectedLevels": list(LEVELS),
        "predictedLevels": list(PREDICTIONS),
        "confusionMatrix": matrix,
        "fixNowRecall": proportion(fix_now_hits, fix_now_total),
        "fixNowPrecision": proportion(fix_now_hits, predicted_fix_now),
        "okFalsePositiveRate": proportion(ok_false_positives, ok_total),
        "fixNowPredictedAsReview": matrix[0][1],
        "fixNowPredictedAsOk": matrix[0][2],
        "unknownOutcomes": unknown,
        "reviewerDisagreement": proportion(disagreements, double_reviewed),
        "doubleReviewedCases": double_reviewed,
    }


def grouped_metrics(
    labels: list[dict[str, Any]], predictions: dict[str, str], scan_by_id: dict[str, dict[str, Any]], field: str
) -> dict[str, Any]:
    groups: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for label in labels:
        if field == "product_type":
            category = scan_by_id[label["case_id"]]["product_type"]
        else:
            category = label[field]
        groups[category].append(label)

    visible = {}
    suppressed = 0
    for category, group in sorted(groups.items()):
        if len(group) < MIN_CATEGORY_SIZE:
            suppressed += 1
        else:
            visible[category] = metrics(group, predictions)
    return {"groups": visible, "suppressedSmallGroupCount": suppressed}


def evaluate(args: argparse.Namespace) -> None:
    ensure_external([
        args.scan_input, args.labels, args.manifest, args.predictions, args.output,
    ])
    _, scan_rows = load_jsonl(args.scan_input)
    _, label_rows = load_jsonl(args.labels)
    _, prediction_rows = load_jsonl(args.predictions)
    try:
        manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
    except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise PilotInputError("cannot read the private freeze manifest") from exc

    scan_bytes = jsonl_bytes(scan_rows)
    labels_bytes = jsonl_bytes(label_rows)
    if manifest.get("protocolVersion") != 1 or manifest.get("scanInputSha256") != sha256(scan_bytes):
        raise PilotInputError("scanner input does not match the pre-prediction freeze manifest")
    if manifest.get("labelsSha256") != sha256(labels_bytes):
        raise PilotInputError("independent labels changed after the pre-prediction freeze")
    try:
        frozen_at = datetime.fromisoformat(manifest["labelsFrozenAtUtc"].replace("Z", "+00:00")).timestamp()
        prediction_mtime = args.predictions.stat().st_mtime
    except (KeyError, OSError, TypeError, ValueError) as exc:
        raise PilotInputError("freeze timestamp or predictions file is missing") from exc
    if prediction_mtime < frozen_at:
        raise PilotInputError("prediction file predates the independent-label freeze")

    scan_by_id = {row.get("case_id"): row for row in scan_rows}
    label_ids = {row.get("case_id") for row in label_rows}
    if len(scan_by_id) != len(scan_rows) or label_ids != set(scan_by_id):
        raise PilotInputError("scan input and frozen labels do not contain the same unique case IDs")
    if manifest.get("caseCount") != len(scan_rows):
        raise PilotInputError("case count does not match the pre-prediction freeze manifest")

    predictions: dict[str, str] = {}
    for line_number, row in enumerate(prediction_rows, start=1):
        if set(row) != {"case_id", "predicted_level"}:
            raise PilotInputError(f"prediction line {line_number} must contain only case_id and predicted_level")
        case_id = row["case_id"]
        level = row["predicted_level"]
        if case_id in predictions or case_id not in label_ids or level not in PREDICTIONS:
            raise PilotInputError(f"invalid, duplicate, or unexpected prediction at line {line_number}")
        predictions[case_id] = level
    if set(predictions) != label_ids:
        raise PilotInputError("predictions must contain exactly one outcome for every frozen case")

    result = {
        "schemaVersion": 1,
        "evaluationMode": "INTERNAL_PILOT_AGGREGATE",
        "sampleSize": len(label_rows),
        "populationPrevalenceEstimate": False,
        "confidenceIntervalNote": (
            "Wilson 95% intervals are descriptive for these observed proportions only; "
            "a purposive or risk-enriched pilot is not a production-prevalence sample."
        ),
        "overall": metrics(label_rows, predictions),
        "byProductType": grouped_metrics(label_rows, predictions, scan_by_id, "product_type"),
        "byCaseSourceCategory": grouped_metrics(label_rows, predictions, scan_by_id, "case_source_category"),
        "byReviewRationaleCategory": grouped_metrics(
            label_rows, predictions, scan_by_id, "review_rationale_category"
        ),
    }
    output = (json.dumps(result, ensure_ascii=False, indent=2, sort_keys=True) + "\n").encode("utf-8")
    write_new_file(args.output, output)
    print(f"Wrote aggregate-only report for {len(label_rows)} cases.")


def parser() -> argparse.ArgumentParser:
    root = argparse.ArgumentParser(description=__doc__)
    commands = root.add_subparsers(dest="command", required=True)
    prepare_parser = commands.add_parser("prepare", help="freeze labels and create blinded scanner input")
    prepare_parser.add_argument("--input", type=Path, required=True)
    prepare_parser.add_argument("--scan-input", type=Path, required=True)
    prepare_parser.add_argument("--labels", type=Path, required=True)
    prepare_parser.add_argument("--manifest", type=Path, required=True)
    prepare_parser.set_defaults(run=prepare)

    evaluate_parser = commands.add_parser("evaluate", help="score frozen labels against scanner outcomes")
    evaluate_parser.add_argument("--scan-input", type=Path, required=True)
    evaluate_parser.add_argument("--labels", type=Path, required=True)
    evaluate_parser.add_argument("--manifest", type=Path, required=True)
    evaluate_parser.add_argument("--predictions", type=Path, required=True)
    evaluate_parser.add_argument("--output", type=Path, required=True)
    evaluate_parser.set_defaults(run=evaluate)
    return root


def main(argv: list[str] | None = None) -> int:
    args = parser().parse_args(argv)
    try:
        args.run(args)
    except PilotInputError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
