#!/usr/bin/env python3
"""Aggregate the two combined PostgreSQL fixture reports using the v1 interval method."""
import argparse
import importlib.util
import json
from pathlib import Path
import subprocess


spec = importlib.util.spec_from_file_location(
    "trademark_quality", Path(__file__).with_name("trademark-quality.py"))
quality = importlib.util.module_from_spec(spec)
spec.loader.exec_module(quality)


def summarize(sample):
    report = sample["report"]
    extended = report["extended"]
    selected = report["candidates"]
    population = report["population"]
    breakdown = report["telemetry"]["breakdown"]
    fallback = sum(row["count"] for row in breakdown if row["reason"] not in {"NONE", "COMPACT", "FUZZY"})
    return {
        "source": sample["source"],
        "marketplace": sample.get("marketplace"),
        "performanceOnly": sample.get("performanceOnly", False),
        "generation": sample.get("generation"),
        "events": sample.get("events"),
        "population": population,
        "candidates": selected,
        "incomplete": report["incomplete"],
        "legacyCandidateRecall": quality.rate(report["foundCandidates"], report["affected"]),
        "candidateRecall": quality.rate(extended["foundCandidates"], extended["affected"]),
        "candidatePrecision": quality.rate(extended["foundCandidates"], selected),
        "findingRecall": quality.rate(report["foundFindings"], report["findings"]),
        "highRecall": quality.rate(report["foundCritical"], report["critical"]),
        **{f"{field}Recall": quality.rate(extended[field]["found"], extended[field]["expected"])
           for field in ("evidence", "metadata", "risk")},
        "missedCases": [case_id for case_id, row in sample.get("cases", {}).items()
                        if row["extended_affected"] and not row["selected"]],
        "missedFindings": report["findings"] - report["foundFindings"],
        "missedHigh": report["critical"] - report["foundCritical"],
        "unexpectedFindings": report["unexpectedFindings"],
        "potentialScanReduction": quality.rate(population - selected, population),
        "fallbackRate": quality.rate(fallback, population),
        "fallbackReasons": [row for row in breakdown if row["reason"] not in {"NONE", "COMPACT", "FUZZY"}],
        "fullFallback": ({"reason": sample["fallback"]["reason"], "population": sample["fallback"]["population"],
                          "candidates": sample["fallback"]["candidates"]}
                         if "fallback" in sample else None),
        "alertPreviews": report["alertPreviews"],
        "caseOutcomes": sample.get("cases"),
        "timing": {"wallNanos": sample["wallNanos"], "terminalReplayNanos": sample["replayNanos"],
                   "telemetry": report["telemetry"]},
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--historical", type=Path, required=True)
    parser.add_argument("--candidate", type=Path, required=True)
    parser.add_argument("--scanner", type=Path, required=True, help="Aggregate from trademark-opt01b.py")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    historical, candidate = (quality.read_json(path) for path in (args.historical, args.candidate))
    for key in ("fixtureSha256", "seed", "normalization", "catalogSha256"):
        if historical[key] != candidate[key]:
            raise ValueError(f"comparison mismatch: {key}")
    result = {
        "schemaVersion": 2,
        "evaluationRevision": subprocess.check_output(
            ["git", "rev-parse", "HEAD"], cwd=Path(__file__).resolve().parents[1], text=True).strip(),
        "scanner": quality.read_json(args.scanner),
        "shadow": [dict(run, results=[summarize(sample) for sample in run["results"]])
                   for run in (historical, candidate)],
        "limitations": ["Synthetic repeated cases across sources and rulesets share the same denominator design.",
                        "Wilson intervals describe these fixtures only. Zero denominators produce null.",
                        "Potential reduction measures fewer B scans. Full A/B costs remain in shadow."],
    }
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
