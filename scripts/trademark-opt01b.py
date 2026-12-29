#!/usr/bin/env python3
"""Compare TM-OPT01B scanner evidence against the immutable v1 recipe."""
import argparse
from collections import Counter, defaultdict
import importlib.util
import json
from pathlib import Path


quality_spec = importlib.util.spec_from_file_location(
    "trademark_quality", Path(__file__).with_name("trademark-quality.py"))
quality = importlib.util.module_from_spec(quality_spec)
quality_spec.loader.exec_module(quality)
FINDING_IDENTITY = ("rule", "risk", "field", "matchType", "mark", "normalizedToken", "start", "end")


def observations(report):
    return {(row["dataset"], row["id"]): row for row in report["observations"]}


def findings(row, high_only=False):
    return Counter(tuple(item[key] for key in FINDING_IDENTITY)
        for item in row["findings"] if not high_only or item["risk"] == "HIGH")


def compare(before, after):
    changes = []
    previous_high = retained_high = previous_high_findings = retained_high_findings = 0
    high_to_ok = correct_to_wrong = wrong_to_correct = new_false_positives = new_false_high = 0
    for old, new in zip(before, after, strict=True):
        expected, a, b = old["expected"], old["actual"], new["actual"]
        old_high, new_high = findings(old, True), findings(new, True)
        previous_high += a == quality.HIGH
        retained_high += a == b == quality.HIGH
        previous_high_findings += old_high.total()
        retained_high_findings += (old_high & new_high).total()
        high_to_ok += a == quality.HIGH and b == quality.OK
        correct_to_wrong += a == expected and b != expected
        wrong_to_correct += a != expected and b == expected
        false_positive = expected == a == quality.OK and b in (quality.HIGH, quality.REVIEW)
        new_false_positives += false_positive
        false_high = expected == quality.OK and a != quality.HIGH and b == quality.HIGH
        new_false_high += false_high
        if (a, old["completeness"], findings(old)) != (b, new["completeness"], findings(new)):
            changes.append({
                "id": old["id"], "dataset": old["dataset"], "expected": expected,
                "before": a, "after": b, "added": list((findings(new) - findings(old)).elements()),
                "removed": list((findings(old) - findings(new)).elements()),
                "reviewRequired": false_positive or false_high or (a == expected and b != expected),
            })
    return {
        "baseline": quality.scanner_metrics(before), "candidate": quality.scanner_metrics(after),
        "previousHigh": previous_high, "retainedHigh": retained_high,
        "previousHighFindings": previous_high_findings, "retainedHighFindings": retained_high_findings,
        "newHighToOk": high_to_ok, "newFalsePositives": new_false_positives, "newFalseHigh": new_false_high,
        "correctToWrong": correct_to_wrong, "wrongToCorrect": wrong_to_correct, "changes": changes,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True, type=Path, help="Raw 11b scan from the unmodified base")
    parser.add_argument("--historical", required=True, type=Path, help="Raw 11b scan with the new code")
    parser.add_argument("--candidate", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args()

    manifest = quality.read_json(quality.SPEC)
    labels, _ = quality.audit(manifest)
    frozen = quality.read_json(quality.SPEC.with_name("observed.json"))["scanner"]
    base, historical, candidate = map(quality.read_json, (args.base, args.historical, args.candidate))
    original, current = observations(base), observations(historical)
    before, after = (quality.scanner_report(raw, labels, manifest) for raw in (historical, candidate))
    for evidence in ("catalog", "ruleset", "datasetSha256", "cohorts"):
        if before[evidence] != frozen[evidence]:
            raise ValueError(f"historical v1 evidence drifted: {evidence}")
    if (original != current or base["ruleset"] != historical["ruleset"]
            or base["datasetSha256"] != historical["datasetSha256"]):
        raise ValueError("Historical per-case results changed against the run on the unmodified base")
    if base["catalog"] != before["catalog"] or before["catalog"] != after["catalog"]:
        raise ValueError("Tracks must use the same catalog")

    groups = defaultdict(list)
    for key in current:
        groups[labels[key]["split"]].append(key)
    new = observations(candidate)
    cohorts = {split: compare([current[k] for k in keys], [new[k] for k in keys]) for split, keys in groups.items()}
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps({
        "schemaVersion": 1, "historicalRuleset": historical["ruleset"], "candidateRuleset": candidate["ruleset"],
        "catalog": before["catalog"], "datasetSha256": before["datasetSha256"],
        "historicalIdenticalRows": len(current), "historicalIdenticalGoldenRows": len(groups["golden"]),
        "findingIdentityFields": FINDING_IDENTITY, "cohorts": cohorts,
    }, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    golden, must = cohorts["golden"], cohorts["regression_subset"]
    if (any(group["previousHigh"] != group["retainedHigh"]
            or group["previousHighFindings"] != group["retainedHighFindings"]
            or group["newFalsePositives"] or group["newFalseHigh"]
            for group in cohorts.values()) or golden["correctToWrong"] or must["correctToWrong"]
            or new[("amazon-us-pod-400.v4.jsonl", "TM-0150")]["actual"] != quality.HIGH):
        raise SystemExit("Candidate failed the synthetic release checks. Inspect the comparison report.")


if __name__ == "__main__":
    main()
