#!/usr/bin/env python3
"""Read only checked-in synthetic fixtures and the matching Surefire reports."""
import argparse
from collections import Counter, defaultdict
from difflib import SequenceMatcher
from hashlib import sha256
from itertools import combinations
import json
from math import sqrt
from pathlib import Path
import re
import subprocess
import unicodedata

ROOT = Path(__file__).resolve().parents[1]
SPEC = ROOT / "eval/trademark/quality/v1/manifest.json"
HIGH, REVIEW, OK = "Cần sửa ngay", "Nên xem", "Ổn"
LEVELS = (HIGH, REVIEW, OK)
INPUTS = ("marketplace", "category", "product_type", "title", "bullets", "description",
          "search_terms", "brand", "tags", "image_text")


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def verified_bytes(entry):
    data = (ROOT / entry["path"]).read_bytes().replace(b"\r\n", b"\n")
    if sha256(data).hexdigest() != entry["sha256"]:
        raise ValueError(f"fixture fingerprint changed: {entry['path']}")
    return data


def normalize(value):
    if isinstance(value, list):
        return tuple(normalize(item) for item in value)
    return " ".join(re.findall(r"[^\W_]+", unicodedata.normalize("NFKC", value or "").casefold()))


def identity(row):
    return {key: row.get(key, "AMAZON" if key == "marketplace" else "") for key in INPUTS}


def refs(group):
    return [dict(dataset=r["dataset"], id=r["id"], label=r["expected_level"]) for r in group]


def audit(manifest):
    rows, datasets = {}, {}
    exact, normalized, families = defaultdict(list), defaultdict(list), defaultdict(list)
    for entry in manifest["datasets"]:
        path = Path(entry["path"])
        cohort = [json.loads(line) for line in verified_bytes(entry).splitlines() if line.strip()]
        if len(cohort) != entry["rows"]:
            raise ValueError(f"fixture row count changed: {path}")
        for row in cohort:
            key = (path.name, row["id"])
            if key in rows or not row["id"] or row["expected_level"] not in LEVELS or not row["title"]:
                raise ValueError(f"invalid or repeated case: {key}")
            row.update(dataset=path.name, split=entry["split"])
            rows[key] = row
            fields = identity(row)
            exact[json.dumps(fields, sort_keys=True, ensure_ascii=False)].append(row)
            normalized[tuple(normalize(v) for v in fields.values())].append(row)
            if row.get("mark_text", ""):
                families[normalize(row["mark_text"])].append(row)
        datasets[path.name] = {
            **entry, "labels": Counter(row["expected_level"] for row in cohort),
            "requiresReview": sum(needs_review(row) for row in cohort),
            "withoutAnnotatedMark": sum(not row.get("mark_text") for row in cohort),
            "withoutAnnotatedField": sum(not row.get("location") for row in cohort),
        }

    overlaps = []
    for family in families.values():
        for a, b in combinations(family, 2):
            title_a, title_b = normalize(a["title"]), normalize(b["title"])
            if a["dataset"] == b["dataset"] or title_a == title_b:
                continue
            similarity = SequenceMatcher(None, title_a, title_b, autojunk=False).ratio()
            if similarity >= 0.92:
                overlaps.append(dict(cases=refs((a, b)), titleSimilarity=round(similarity, 4),
                                     needsAdjudication=a["expected_level"] != b["expected_level"],
                                     crossesFrozenSplit=(a["split"] == "frozen_public") != (b["split"] == "frozen_public")))
    fixture = json.loads(verified_bytes(manifest["shadow"]))
    if fixture["schemaVersion"] != 1:
        raise ValueError("unsupported shadow fixture version")
    for scenario in fixture["scenarios"]:
        for side in ("previous", "candidate"):
            records = scenario[side]
            serials = {mark["serial"] for mark in records}
            if len(serials) != len(records) or any(not re.fullmatch(r"[0-9]{8}", serial) for serial in serials):
                raise ValueError(f"invalid shadow serials: {scenario['id']} {side}")
            for mark in records:
                classes = mark.get("classes", [25])
                if (not mark["mark"].strip() or mark.get("status", "REGISTERED") not in ("PENDING", "REGISTERED")
                        or not classes or len(set(classes)) != len(classes)
                        or any(type(number) is not int or not 1 <= number <= 45 for number in classes)):
                    raise ValueError(f"invalid shadow status or Nice class: {scenario['id']} {mark['serial']}")
    ids = {(s["id"], r["id"]) for s in fixture["scenarios"] for r in s["listings"]}
    if len(ids) != sum(len(s["listings"]) for s in fixture["scenarios"]):
        raise ValueError("duplicate shadow fixture identity")
    duplicates = [refs(group) for group in normalized.values() if len(group) > 1]
    return rows, {
        "datasets": datasets, "rows": len(rows), "uniqueExact": len(exact), "uniqueNormalized": len(normalized),
        "exactDuplicateGroups": sum(len(group) > 1 for group in exact.values()),
        "normalizedDuplicateGroups": duplicates,
        "conflictingLabels": [group for group in duplicates if len({r["label"] for r in group}) > 1],
        "annotatedMarkFamilies": len(families),
        "nearPairsWithinAnnotatedMarkAcrossDatasets": overlaps,
        "newShadowCases": len(ids),
    }


def needs_review(row):
    return bool(row.get("needs_lookup") or row.get("needs_human_verification"))


def rate(n, d):
    if not d:
        return {"n": n, "d": d, "value": None, "wilson95": None}
    if not 0 <= n <= d:
        raise ValueError(f"invalid ratio: {n}/{d}")
    p, z = n / d, 1.959963984540054
    scale = 1 + z * z / d
    midpoint = (p + z * z / (2 * d)) / scale
    half = z * sqrt(p * (1 - p) / d + z * z / (4 * d * d)) / scale
    return {"n": n, "d": d, "value": p, "wilson95": [max(0, midpoint - half), min(1, midpoint + half)]}


def scanner_metrics(cases):
    matrix = {label: {actual: 0 for actual in (*LEVELS, "ABSTAINED")} for label in LEVELS}
    for row in cases:
        matrix[row["expected"]][row["actual"] or "ABSTAINED"] += 1
    tp = sum(matrix[e][a] for e in (HIGH, REVIEW) for a in (HIGH, REVIEW))
    fp, tn = matrix[OK][HIGH] + matrix[OK][REVIEW], matrix[OK][OK]
    fn = matrix[HIGH][OK] + matrix[REVIEW][OK]
    abstained_positive = matrix[HIGH]["ABSTAINED"] + matrix[REVIEW]["ABSTAINED"]
    high = sum(matrix[HIGH].values())
    return {"rows": len(cases), "matrix": matrix, "tp": tp, "fp": fp, "tn": tn, "fn": fn,
            "binaryPrecision": rate(tp, tp + fp), "binaryRecall": rate(tp, tp + fn + abstained_positive),
            "binaryF1": rate(2 * tp, 2 * tp + fp + fn + abstained_positive)["value"],
            "falsePositiveRate": rate(fp, sum(matrix[OK].values())), "falseNegativeRate": rate(fn, tp + fn + abstained_positive),
            "highRecall": rate(matrix[HIGH][HIGH], high),
            "highPrecision": rate(matrix[HIGH][HIGH], sum(r[HIGH] for r in matrix.values())),
            "highToOk": matrix[HIGH][OK], "highToReview": matrix[HIGH][REVIEW],
            "incomplete": rate(sum(r["ABSTAINED"] for r in matrix.values()), len(cases))}


def scanner_report(raw, rows, manifest):
    expected_files = {
        Path(e["path"]).name: e["sha256"] for e in manifest["datasets"]
        if e["split"] != "separate_served_ruleset"
    }
    if raw["datasetSha256"] != expected_files:
        raise ValueError("scanner report was produced with a different manifest")
    groups, case_types, rule_fp, failures = defaultdict(list), defaultdict(list), Counter(), []
    by_dataset, by_field = defaultdict(list), defaultdict(list)
    seen, duplicate_findings = set(), 0
    for item in raw["observations"]:
        key = (item["dataset"], item["id"])
        label = rows[key]
        if key in seen or item["expected"] != label["expected_level"]:
            raise ValueError(f"duplicate scan or label disagreement: {key}")
        if (item["actual"] is not None and
                (item["actual"] not in LEVELS or item["completeness"] != "COMPLETE")):
            raise ValueError(f"risk must be separate from incomplete evidence: {key}")
        seen.add(key)
        kind = label.get("case_type") or label.get("group", "unspecified")
        groups[label["split"]].append(item)
        by_dataset[item["dataset"]].append(item)
        if label.get("location"):
            by_field[label["location"]].append(item)
        duplicate_findings += len(item["findings"]) - len({
            (f["rule"], f["risk"], f["field"], f["mark"], f["start"], f["end"]) for f in item["findings"]
        })
        if label["split"] == "golden":
            case_types[kind].append(item)
            groups["golden_review_required" if needs_review(label) else "golden_without_review_flag"].append(item)
            if item["expected"] == OK and item["actual"] in (HIGH, REVIEW):
                rule_fp.update({f["rule"] for f in item["findings"] if f["risk"] in ("HIGH", "MEDIUM")})
        if item["expected"] == HIGH and item["actual"] != HIGH:
            failures.append({**item, "caseType": kind, "annotatedMark": label.get("mark_text"),
                             "annotatedField": label.get("location"), "needsReview": needs_review(label)})
    if seen != {key for key in rows if key[0] in expected_files}:
        raise ValueError("missing declared scanner observations")
    result = {key: value for key, value in raw.items() if key != "observations"}
    return {**result, "cohorts": {k: scanner_metrics(v) for k, v in groups.items()},
            "goldenByCaseType": {k: scanner_metrics(v) for k, v in case_types.items()},
            "byDataset": {k: scanner_metrics(v) for k, v in by_dataset.items()},
            "byAnnotatedField": {k: scanner_metrics(v) for k, v in by_field.items()},
            "duplicateFindingIdentities": duplicate_findings,
            "goldenFalsePositiveRulePresence": rule_fp, "highFailures": failures}


def shadow_report(raw, manifest):
    if raw["fixtureSha256"] != manifest["shadow"]["sha256"]:
        raise ValueError("shadow report was produced with a different fixture")
    for scenario in raw["scenarios"]:
        run = scenario["run"]
        processed = run["processed"]
        if run["state"] == "COMPLETE" and processed != run["population"]:
            raise ValueError("complete shadow report has an incomplete roster")
        scenario["metrics"] = {
            "candidateRecall": rate(run["foundCandidates"], run["affected"]),
            "candidatePrecision": rate(run["foundCandidates"], run["candidates"]),
            "findingRecall": rate(run["foundFindings"], run["findings"]),
            "criticalRecall": rate(run["foundCritical"], run["critical"]),
            "potentialScanReduction": rate(processed - run["candidates"], processed),
            "missedListings": run["affected"] - run["foundCandidates"],
            "missedFindings": run["findings"] - run["foundFindings"],
            "missedHigh": run["critical"] - run["foundCritical"],
            "shadowRowsPerSecond": (processed * 1e9 / sum(scenario["checkpointNanos"])) if processed else None,
        }
        extended = run.get("extended")
        if extended is not None:
            scenario["extendedMetrics"] = {
                "candidateRecall": rate(extended["foundCandidates"], extended["affected"]),
                **{f"{kind}Recall": rate(extended[kind]["found"], extended[kind]["expected"])
                   for kind in ("evidence", "metadata", "risk")},
            }
        cases = scenario.get("cases", [])
        if not scenario["performanceOnly"] and processed != len(cases):
            raise ValueError("shadow case journal does not cover the roster")
        groups = defaultdict(list)
        for case in cases:
            groups[case["group"]].append(case)
        scenario["groups"] = {
            name: {"rows": len(items), "selected": sum(c["selected"] for c in items),
                   "candidateRecall": rate(sum(c["selected"] and c["affected"] for c in items), sum(c["affected"] for c in items)),
                   "findingRecall": rate(sum(c["matched_findings"] for c in items), sum(c["reference_findings"] for c in items)),
                   "criticalRecall": rate(sum(c["matched_critical"] for c in items), sum(c["reference_critical"] for c in items)),
                   "incomplete": sum(c["incomplete"] for c in items)}
            for name, items in groups.items()
        }
    cohorts = [scenario for scenario in raw["scenarios"] if not scenario["performanceOnly"]]
    complete = [scenario["run"] for scenario in cohorts if scenario["run"]["state"] == "COMPLETE"]
    totals = {key: sum(run[key] for run in complete) for key in (
        "processed", "candidates", "affected", "foundCandidates", "findings", "foundFindings",
        "critical", "foundCritical", "incomplete", "alertPreviews")}
    raw["qualitySummary"] = {
        **totals, "scenarios": len(cohorts),
        "blocked": rate(sum(s["run"]["state"] == "BLOCKED" for s in cohorts), len(cohorts)),
        "candidateRecall": rate(totals["foundCandidates"], totals["affected"]),
        "candidatePrecision": rate(totals["foundCandidates"], totals["candidates"]),
        "findingRecall": rate(totals["foundFindings"], totals["findings"]),
        "criticalRecall": rate(totals["foundCritical"], totals["critical"]),
        "potentialScanReduction": rate(totals["processed"] - totals["candidates"], totals["processed"]),
    }
    measured = [run["extended"] for run in complete if run.get("extended") is not None]
    if measured:
        if len(measured) != len(complete):
            raise ValueError("cannot combine completed runs with different evidence oracles")
        raw["extendedQualitySummary"] = {
            "candidateRecall": rate(sum(r["foundCandidates"] for r in measured), sum(r["affected"] for r in measured)),
            **{f"{kind}Recall": rate(sum(r[kind]["found"] for r in measured), sum(r[kind]["expected"] for r in measured))
               for kind in ("evidence", "metadata", "risk")},
        }
    return raw


def compare_shadow(before, after):
    if before["ruleset"] != after["ruleset"] or before["fixtureSha256"] != after["fixtureSha256"]:
        raise ValueError("baseline ruleset or shadow fixture differs")
    left = {scenario["scenario"]: scenario for scenario in before["scenarios"]}
    right = {scenario["scenario"]: scenario for scenario in after["scenarios"]}
    if left.keys() != right.keys():
        raise ValueError("baseline and current shadow scenarios differ")
    reference_keys = ("affected", "incomplete", "reference_findings", "reference_critical", "referenceB")
    for name, old in left.items():
        new = right[name]
        for key in ("catalogFixtureSha256", "performanceOnly"):
            if old[key] != new[key]:
                raise ValueError(f"{name}: fixture mismatch in {key}")
        for key in ("population", "processed", "state", "affected", "findings", "critical", "incomplete"):
            if old["run"][key] != new["run"][key]:
                raise ValueError(f"{name}: original oracle differs on {key}")
        old_refs = {row["id"]: [row[key] for key in reference_keys] for row in old.get("cases", [])}
        new_refs = {row["id"]: [row[key] for key in reference_keys] for row in new.get("cases", [])}
        if old_refs != new_refs:
            raise ValueError(f"{name}: original case-level reference differs")


def show(ratio):
    if ratio["value"] is None:
        return "N/A (0/0)"
    lo, hi = ratio["wilson95"]
    return f"{ratio['n']}/{ratio['d']} ({ratio['value']:.1%}, Wilson 95% {lo:.1%}–{hi:.1%})"


def markdown(report):
    task = "TM-OPT02A" if "shadowBefore" in report else "TM-QA01"
    lines = [f"# Kết quả {task}", "", f"Commit tạo báo cáo `{report['gitSha']}`.", "",
             "Khoảng Wilson chỉ mô tả cohort tổng hợp dưới giả định nhị thức. Dữ liệu không đại diện production.", "",
             "## A. Scanner so với nhãn", "", "| Tập | Precision | Recall | HIGH recall | HIGH → Ổn | FP trên Ổn |",
             "| --- | --- | --- | --- | ---: | --- |"]
    for name, m in report.get("scanner", {}).get("cohorts", {}).items():
        lines.append(f"| {name} | {show(m['binaryPrecision'])} | {show(m['binaryRecall'])} | {show(m['highRecall'])}"
                     f" | {m['highToOk']} | {show(m['falsePositiveRate'])} |")
    lines += ["", "## B. Candidate so với full A/B", "",
              "| Kịch bản | Listing | Candidate recall | Finding recall | HIGH recall | Giảm lượt B dự kiến |",
              "| --- | ---: | --- | --- | --- | --- |"]
    for scenario in report.get("shadow", {}).get("scenarios", []):
        run, m = scenario["run"], scenario["metrics"]
        lines.append(f"| {scenario['scenario']} | {run['processed']} | {show(m['candidateRecall'])}"
                     f" | {show(m['findingRecall'])} | {show(m['criticalRecall'])} | {show(m['potentialScanReduction'])} |")
    if "shadowBefore" in report:
        lines += ["", "## Đối chiếu oracle giữ nguyên", "",
                  "| Chỉ số | Trước | Sau |", "| --- | --- | --- |"]
        for label, key in (("Candidate recall", "candidateRecall"), ("Candidate precision", "candidatePrecision"),
                           ("Finding recall", "findingRecall"), ("HIGH recall", "criticalRecall"),
                           ("Giảm lượt B dự kiến", "potentialScanReduction")):
            lines.append(f"| {label} | {show(report['shadowBefore']['qualitySummary'][key])} "
                         f"| {show(report['shadow']['qualitySummary'][key])} |")
    extended = report.get("shadow", {}).get("extendedQualitySummary")
    if extended is not None:
        lines += ["", "## Oracle mở rộng", ""]
        lines.extend(f"- {kind}: {show(value)}" for kind, value in extended.items())
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--scanner", type=Path)
    parser.add_argument("--shadow", type=Path)
    parser.add_argument("--shadow-before", type=Path, help="Raw Track B measurements from the unchanged base")
    parser.add_argument("--golden-reference", type=Path,
                        help="Existing production-equivalent-synthetic.json from a pinned baseline run")
    args = parser.parse_args()
    manifest = read_json(SPEC)
    rows, inventory = audit(manifest)
    report = {"schemaVersion": 1, "gitSha": subprocess.check_output(
        ["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
        "dirtyWorktree": bool(subprocess.check_output(["git", "status", "--porcelain"], cwd=ROOT)),
        "audit": inventory}
    if args.golden_reference and not args.scanner:
        parser.error("--golden-reference requires --scanner")
    if args.scanner:
        scanner = read_json(args.scanner)
        report["scanner"] = scanner_report(scanner, rows, manifest)
        if args.golden_reference:
            baseline = read_json(args.golden_reference)
            if baseline["ruleset"] != scanner["ruleset"] or baseline["catalog"]["sha256"] != scanner["catalog"]["sha256"]:
                raise ValueError("baseline ruleset or catalog differs")
            for name, fingerprint in baseline["datasetSha256"].items():
                if name in scanner["datasetSha256"] and scanner["datasetSha256"][name] != fingerprint:
                    raise ValueError(f"baseline dataset differs: {name}")
            current = {row["id"]: row["actual"] for row in scanner["observations"]
                       if rows[(row["dataset"], row["id"])]["split"] == "golden"}
            if set(current) != {row["id"] for row in baseline["cases"]}:
                raise ValueError("baseline and current golden identities differ")
            report["scanner"]["goldenComparison"] = {
                "referenceSha256": sha256(args.golden_reference.read_bytes()).hexdigest(),
                "changes": [dict(id=row["id"], expected=row["expected"], baseline=row["oldLevel"], actual=current[row["id"]])
                            for row in baseline["cases"] if row["oldLevel"] != current[row["id"]]]
            }
    if args.shadow:
        report["shadow"] = shadow_report(read_json(args.shadow), manifest)
    if args.shadow_before:
        if not args.shadow:
            parser.error("--shadow-before requires --shadow")
        report["shadowBefore"] = shadow_report(read_json(args.shadow_before), manifest)
        compare_shadow(report["shadowBefore"], report["shadow"])
        report["shadowMeasurementSha256"] = {
            "before": sha256(args.shadow_before.read_bytes()).hexdigest(),
            "after": sha256(args.shadow.read_bytes()).hexdigest(),
        }
    filename = "tm-opt02a" if args.shadow_before else "tm-qa01"
    args.out.mkdir(parents=True, exist_ok=True)
    (args.out / f"{filename}.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    (args.out / f"{filename}.md").write_text(markdown(report), encoding="utf-8")


if __name__ == "__main__":
    main()
