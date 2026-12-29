#!/usr/bin/env python3
"""Join TM-QA01 scanner observations to test-only evidence and evaluate frozen synthetic cohorts."""
import argparse
from collections import Counter, defaultdict
from hashlib import sha256
import importlib.util
import json
from pathlib import Path
import random

LOADER = importlib.util.spec_from_file_location("tm_quality", Path(__file__).with_name("trademark-quality.py"))
v1 = importlib.util.module_from_spec(LOADER)
LOADER.loader.exec_module(v1)
HIGH, REVIEW, OK = v1.LEVELS
ROOT = v1.ROOT
TARGET = ROOT / "trademark-scanner/target"
INVENTORY = "failures.v1.jsonl"
SUMMARY = "observed.v1.json"
LEVEL_NAMES = {"HIGH": HIGH, "MEDIUM": REVIEW, "LOW": OK, "UNKNOWN": None}
PRINTED = {"image_text", "design_text", "image_ocr", "printed_text"}
FIELD_ALIASES = {"bullets": "bullet_points", "bullet": "bullet_points"}
MODES = {"OFF": "Step5", "H1": "H1", "H2": "H2", "H3": "H3"}
FP_CATEGORIES = (
    "GENERIC_DICTIONARY_WORD", "DESCRIPTIVE_PRODUCT_USAGE", "BRAND_FIELD_USAGE",
    "UNRELATED_CATEGORY_ANNOTATED", "COLOR_DESCRIPTION", "GEOGRAPHIC_DESCRIPTION",
    "SPORTS_TEAM_AMBIGUITY", "PARTIAL_TOKEN_OVERLAP", "FUZZY_COLLISION_CANDIDATE",
    "CONTEXT_INSUFFICIENT", "ANNOTATION_UNCERTAIN", "COLOR_RULE_PRESENT",
)


def key(row):
    return row["dataset"], row["id"]


def payload(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def metrics(rows, interval=False):
    result = v1.scanner_metrics(rows)
    tp, fp, fn = (result[k] for k in ("tp", "fp", "fn"))
    abstained = sum(result["matrix"][level]["ABSTAINED"] for level in (HIGH, REVIEW))
    result["binaryF1Terms"] = {"n": 2 * tp, "d": 2 * tp + fp + fn + abstained}
    result["completenessRate"] = v1.rate(
        sum(row.get("completeness") == "INCOMPLETE" for row in rows), len(rows)
    ) if all("completeness" in row for row in rows) else None
    if interval and rows:
        # Percentile bootstrap conditional on this empirical roster, with deterministic resampling.
        weights = [tp, fp + fn + abstained, len(rows) - tp - fp - fn - abstained]
        rng = random.Random(101)
        samples = []
        for _ in range(1000):
            draw = rng.choices((0, 1, 2), weights=weights, k=len(rows))
            positive, error = draw.count(0), draw.count(1)
            if positive or error:
                samples.append(2 * positive / (2 * positive + error))
        samples.sort()
        result["binaryF1Bootstrap95"] = [samples[(len(samples) - 1) * p // 1000] for p in (25, 975)] if samples else None
    return result


def scope(row, evidence):
    fields = evidence["normalizedInput"]
    location = row.get("location")
    root = FIELD_ALIASES.get(location, location)
    mark = evidence["annotatedMarkKey"]
    exact_surface = [name for name, tokens in fields.items() if mark and f" {mark} " in f" {' '.join(tokens)} "]
    if location in PRINTED:
        input_coverage = "PRINTED_NOT_PASSED"
    elif location and any(name.split("[")[0] == root for name in fields):
        input_coverage = "ANNOTATED_FIELD_PASSED"
    elif location:
        input_coverage = "ANNOTATED_FIELD_NOT_PASSED"
    else:
        input_coverage = "ANNOTATED_FIELD_UNKNOWN"
    catalog = "PRESENT" if evidence["record"] else "MISSING_KEY" if mark else "UNKNOWN_ANNOTATION"
    return {"catalog": catalog, "input": input_coverage, "exactSurfaceFields": exact_surface}


def fp_categories(row, findings):
    text = v1.normalize(" ".join([row["title"], row.get("reason") or ""]))
    tags = set()
    kind = row.get("case_type") or row.get("group") or ""
    if kind == "generic_word_trap" or "ordinary_meaning" in kind or "ordinary sense" in text:
        tags.update(("GENERIC_DICTIONARY_WORD", "DESCRIPTIVE_PRODUCT_USAGE"))
    if "outside the mark s goods" in text:
        tags.add("UNRELATED_CATEGORY_ANNOTATED")
    if any(word in text for word in ("color description", "colour description", "colorway")):
        tags.add("COLOR_DESCRIPTION")
    if any(word in text for word in ("river delta", "mount everest", "mountain summit", "geographic")):
        tags.add("GEOGRAPHIC_DESCRIPTION")
    if "team_nickname" in kind or "sports coach" in text or "polo horse" in text:
        tags.add("SPORTS_TEAM_AMBIGUITY")
    if any(f["field"] in {"brand", "shop_name"} for f in findings):
        tags.add("BRAND_FIELD_USAGE")
    if any(f["matchType"] == "FUZZY" for f in findings):
        tags.add("FUZZY_COLLISION_CANDIDATE")
    if any(f["mark"] and f["normalizedToken"]
           and v1.normalize(f["mark"]) in v1.normalize(f["normalizedToken"]).split()
           and " " in v1.normalize(f["normalizedToken"]) for f in findings):
        tags.add("PARTIAL_TOKEN_OVERLAP")
    if any(f["rule"] in {"pure_color_description", "color_name_contains_mark"} for f in findings):
        tags.add("COLOR_RULE_PRESENT")
    if v1.needs_review(row) or row.get("label_confidence") in {"low", "medium"}:
        tags.add("ANNOTATION_UNCERTAIN")
    context = {"GENERIC_DICTIONARY_WORD", "DESCRIPTIVE_PRODUCT_USAGE", "GEOGRAPHIC_DESCRIPTION",
               "COLOR_DESCRIPTION", "SPORTS_TEAM_AMBIGUITY", "BRAND_FIELD_USAGE"}
    if not tags.intersection(context):
        tags.add("CONTEXT_INSUFFICIENT")
    return sorted(tags)


def finding_state(item, evidence):
    findings = item["findings"]
    mark = evidence["annotatedMarkKey"]
    record = evidence["record"]
    annotated_form = v1.normalize(record["display"] if record else mark)
    relevant = [f for f in findings if annotated_form and v1.normalize(f["mark"]) == annotated_form]
    if not findings:
        state = "NO_FINDING"
    elif relevant:
        state = "ANNOTATED_MARK_FINDING"
    elif mark:
        state = "OTHER_MARK_OR_UNVERIFIED_ALIAS"
    else:
        state = "ANNOTATION_WITHOUT_MARK"
    return state, relevant


def attribute(row, item, evidence, coverage, conflict, max_exact):
    findings = item["findings"]
    state, relevant = finding_state(item, evidence)
    candidates = []

    def add(cause, confidence, proof):
        candidates.append({"cause": cause, "confidence": confidence, "evidence": proof})

    fp = row["expected_level"] == OK
    tags = fp_categories(row, [f for f in findings if f["risk"] in {"HIGH", "MEDIUM"}]) if fp else []
    if conflict:
        add("ANNOTATION_CONFLICT", "CONFIRMED", "Identical annotated input carries different risk labels.")
    if fp:
        add("CONTEXT_RELEVANCE_GAP", "SUSPECTED",
            "Synthetic annotation and returned flags disagree. Categories are review leads and may overlap.")
    else:
        if coverage["input"] == "PRINTED_NOT_PASSED":
            add("PRINTED_TEXT_NOT_EVALUATED", "CONFIRMED", "The annotated image/printed surface was omitted by the historical recipe.")
        elif coverage["input"] == "ANNOTATED_FIELD_NOT_PASSED":
            add("INPUT_FIELD_NOT_EVALUATED", "CONFIRMED", "The specified field has no input in the scanner context.")
        if coverage["catalog"] == "MISSING_KEY":
            if state != "OTHER_MARK_OR_UNVERIFIED_ALIAS" or coverage["exactSurfaceFields"]:
                add("CATALOG_MISSING", "CONFIRMED", "Exact normalized annotation key is absent from synthetic-reference-v1.")
            else:
                add("CATALOG_MISSING", "SUSPECTED", "The annotation key is absent. A different hit may be an alias or a collision.")
        if (coverage["catalog"] == "PRESENT" and coverage["exactSurfaceFields"] and not relevant
                and len(evidence["annotatedMarkKey"].split()) > max_exact):
            add("MATCHING_GAP", "CONFIRMED", "The exact mark is present in scanned text and catalog, beyond maxExactTokens.")
        if any(f["risk"] == "HIGH" for f in relevant) and item["actual"] != HIGH and item["completeness"] == "COMPLETE":
            add("SCORING_GAP", "CONFIRMED", "A relevant HIGH finding did not reach the complete scan's overall HIGH.")
        if not candidates:
            add("INSUFFICIENT_EVIDENCE", "UNRESOLVED",
                "Available records and returned findings do not isolate an input, retrieval, precedence or scoring cause.")
    return candidates[0], candidates[1:], tags, state, relevant


def requested_group(row, observation):
    cohort, expected, actual = row["split"], observation["expected"], observation["actual"]
    if cohort == "golden" and expected == OK and actual in (HIGH, REVIEW):
        return "golden_ok_flagged"
    if expected == HIGH and actual == OK:
        return f"{cohort}_high_to_ok"
    if cohort == "golden" and expected == HIGH and actual == REVIEW:
        return "golden_high_to_review"
    return None


def input_id(row):
    return sha256(payload(v1.identity(row)).encode()).hexdigest()


def collect(raw, metadata, rows, manifest):
    v1.scanner_report(raw, rows, manifest)
    if (metadata["datasetSha256"] != raw["datasetSha256"]
            or metadata["rulesetSha256"] != raw["ruleset"]["sha256"]
            or metadata["catalogSha256"] != raw["catalog"]["sha256"]
            or len(metadata["register"]) != raw["catalog"]["count"]):
        raise ValueError("Input evidence does not use the same recipe and catalog")
    by_key = {key(row): row for row in metadata["observations"]}
    if len(by_key) != len(metadata["observations"]) or by_key.keys() != {key(row) for row in raw["observations"]}:
        raise ValueError("Input and scanner observation rosters differ")
    fingerprints = {k: input_id(row) for k, row in rows.items()}
    members = defaultdict(list)
    for k in sorted(rows):
        row = rows[k]
        members[fingerprints[k]].append({"dataset": k[0], "caseId": k[1], "expected": row["expected_level"]})
    coverage_groups = defaultdict(list)
    input_pairs = defaultdict(lambda: {"before": [], "after": []})
    inventory = {}
    selection = Counter()
    details = {}
    for item in raw["observations"]:
        k = key(item)
        row, evidence = rows[k], by_key[k]
        coverage = scope(row, evidence)
        details[k] = coverage
        cohort = row["split"]
        for name in (cohort, f"dataset/{k[0]}", f"{cohort}/catalog/{coverage['catalog']}", f"{cohort}/input/{coverage['input']}"):
            coverage_groups[name].append(item)
        if coverage["catalog"] == "PRESENT" and coverage["input"] == "ANNOTATED_FIELD_PASSED":
            coverage_groups[f"{cohort}/joint_explicit_coverage"].append(item)
        if coverage["catalog"] == "PRESENT" and coverage["exactSurfaceFields"] and coverage["input"] != "PRINTED_NOT_PASSED":
            coverage_groups[f"{cohort}/joint_observed_surface"].append(item)
        product_hint = row.get("product_type") or row.get("category") or "unspecified"
        coverage_groups[f"{cohort}/fixture-product/{product_hint}"].append(item)
        if row.get("case_type") or row.get("group"):
            coverage_groups[f"{cohort}/scenario/{row.get('case_type') or row['group']}"].append(item)
        for rule in {finding["rule"] for finding in item["findings"]}:
            coverage_groups[f"{cohort}/rule-present/{rule}"].append(item)
        printed = evidence["providedPrinted"]
        if printed is not None:
            overall = max((item["actual"], LEVEL_NAMES[printed["risk"]]), key=risk_order)
            complete = printed["completeness"] == item["completeness"] == "COMPLETE"
            input_pairs[cohort]["before"].append(item)
            input_pairs[cohort]["after"].append({**item, "actual": overall if complete else None,
                                                 "completeness": "COMPLETE" if complete else "INCOMPLETE"})
        group = requested_group(row, item)
        if group is None:
            continue
        identity = fingerprints[k]
        selection[group] += 1
        record = evidence["record"]
        conflict = len({member["expected"] for member in members[identity]}) > 1
        primary, secondary, tags, state, relevant = attribute(
            row, item, evidence, coverage, conflict, metadata["matching"]["maxExactTokens"])
        observation = {
            "caseId": k[1], "dataset": k[0], "datasetVersion": raw["datasetSha256"][k[0]], "selection": group,
            "expectedRisk": item["expected"], "actualRisk": item["actual"], "annotatedField": row.get("location"),
            "scannedFields": list(evidence["normalizedInput"]), "expectedMark": row.get("mark_text"),
            "expectedMarkNormalized": evidence["annotatedMarkKey"] or None,
            "catalogRecordPresence": coverage["catalog"], "catalogStatus": record["status"] if record else None,
            "niceClasses": record["niceClasses"] if record else [], "catalogRecord": record,
            "inputCoverage": coverage["input"], "exactSurfaceFields": coverage["exactSurfaceFields"],
            "normalizedInput": evidence["normalizedInput"], "findings": item["findings"],
            "ruleIds": sorted({finding["rule"] for finding in item["findings"]}), "completeness": item["completeness"],
            "primary": primary, "secondary": secondary, "findingState": state, "relevantFindings": relevant,
            "fpReviewCategories": tags, "reviewerRequired": True, "fixtureReviewFlag": v1.needs_review(row),
            "labelConfidence": row.get("label_confidence"), "scenario": row.get("case_type") or row.get("group"),
            "productType": row.get("product_type"),
            "reproduction": {
                "run": "./mvnw -B -pl trademark-scanner "
                       "'-Dtest=GoldenHarnessTest#qualityBenchmarkScannerEvidence,"
                       "TrademarkCoverageResearchTest#historicalInputAndCatalogEvidence' test",
                "inspect": f"python scripts/trademark-opt01a.py --case {k[1]}",
            },
            "providedTextReplay": evidence["providedPrinted"] if coverage["input"] == "PRINTED_NOT_PASSED" else None,
        }
        case = inventory.setdefault(identity, {"identity": identity, "members": members[identity], "observations": []})
        case["observations"].append(observation)
    return inventory, selection, coverage_groups, input_pairs, details


def risk_order(value):
    return {None: -1, OK: 0, REVIEW: 1, HIGH: 2}[value]


def transitions(rows):
    return {
        "baselineHigh": sum(row["oldLevel"] == HIGH for row in rows),
        "baselineHighPreserved": sum(row["oldLevel"] == row["newLevel"] == HIGH for row in rows),
        "baselineHighToReview": [row["id"] for row in rows if row["oldLevel"] == HIGH and row["newLevel"] == REVIEW],
        "baselineHighToOk": [row["id"] for row in rows if row["oldLevel"] == HIGH and row["newLevel"] == OK],
        "correctToIncorrect": [row["id"] for row in rows if row["oldLevel"] == row["expected"] != row["newLevel"]],
        "incorrectToCorrect": [row["id"] for row in rows if row["oldLevel"] != row["expected"] == row["newLevel"]],
    }


def scorer_comparison(raw, details, coverage_groups):
    fair = v1.read_json(TARGET / "production-equivalent-synthetic.json")
    hybrid = v1.read_json(TARGET / "tm-opt01a-hybrid-cases.json")
    if fair["ruleset"] != raw["ruleset"] or fair["catalog"]["sha256"] != raw["catalog"]["sha256"]:
        raise ValueError("Scorer reports use a different ruleset or catalog")
    for name, digest in fair["datasetSha256"].items():
        if name in raw["datasetSha256"] and raw["datasetSha256"][name] != digest:
            raise ValueError(f"Scorer report uses a different dataset version: {name}")
    historical = {item["id"]: item for item in raw["observations"] if item["dataset"] != "must-catch.jsonl"}
    fp_ids = {item["id"] for item in coverage_groups["golden"] if item["expected"] == OK and item["actual"] != OK}
    context_ids = {item["id"] for name, group in coverage_groups.items()
                   if name.startswith("golden/scenario/") and ("generic_word_trap" in name or "ordinary_meaning" in name)
                   for item in group if item["expected"] == OK}
    cohorts = {
        "golden": coverage_groups["golden"], "regression_subset": coverage_groups["regression_subset"],
        "frozenDecember": coverage_groups["dataset/heldout-2026-12.v1.jsonl"],
        "frozenJanuary": coverage_groups["dataset/heldout-2027-01.v2.jsonl"],
    }
    comparison = {"legacy": {name: metrics(rows, True) for name, rows in cohorts.items()}}
    for code, mode in MODES.items():
        comparison[mode] = {}
        for cohort, old_rows in cohorts.items():
            rows = hybrid[code][cohort]
            old = {r["id"]: r for r in old_rows}
            if ({(r["id"], r["expected"], r["oldLevel"]) for r in rows}
                    != {(r["id"], r["expected"], r["actual"]) for r in old_rows} or len(rows) != len(old_rows)):
                raise ValueError(f"Scorer roster or legacy levels differ: {mode}/{cohort}")
            comparison[mode][cohort] = {
                "metrics": metrics([{"expected": row["expected"], "actual": row["newLevel"]} for row in rows], True),
                **transitions(rows),
            }
            if cohort == "golden":
                covered = []
                for row in rows:
                    item = historical[row["id"]]
                    cov = details[key(item)]
                    if cov["catalog"] == "PRESENT" and cov["exactSurfaceFields"] and cov["input"] != "PRINTED_NOT_PASSED":
                        covered.append(row)
                comparison[mode][cohort].update(
                    observedCatalogAndSurface=metrics([{"expected": r["expected"], "actual": r["newLevel"]} for r in covered]),
                    commonWordFp=v1.rate(sum(r["id"] in context_ids and r["newLevel"] != OK for r in rows), len(context_ids)),
                    remainingLegacyFp=sum(r["id"] in fp_ids and r["newLevel"] != OK for r in rows),
                )
            if cohort == "regression_subset":
                known = set(fair["knownGaps"])
                comparison[mode][cohort]["failuresOutsideKnownGaps"] = [
                    row["id"] for row in rows if row["id"] not in known and row["newLevel"] != HIGH
                ]
    comparison["legacy"]["commonWordFp"] = v1.rate(len(fp_ids & context_ids), len(context_ids))
    comparison["step5ReleaseEligible"] = fair["releaseEligible"]
    comparison["step5ReleaseFailureReasons"] = fair["releaseFailureReasons"]
    comparison["snapshot"] = fair["snapshot"]
    comparison["step5Reproductions"] = {
        row["id"]: row for row in fair["cases"] if row["id"] in {"TM-0034", "TM-0060", "TM-0144", "HARD-123"}
    }
    comparison["findingLevelPreservation"] = "UNMEASURED: comparison exports listing levels; H1/H2/H3 do not emit comparable production findings."
    comparison["candidateCompleteness"] = "UNMEASURED: existing candidate adapter tests listing text with a complete test register; it does not run strict workspace evidence."
    return comparison


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=ROOT / "target/tm-opt01a")
    parser.add_argument("--case", help="Read one case from the committed inventory or the supplied output directory")
    args = parser.parse_args()
    if args.case:
        inventory = args.out / INVENTORY
        if not inventory.exists():
            inventory = ROOT / "docs/quality/trademark/research" / INVENTORY
        cases = map(json.loads, inventory.read_text(encoding="utf-8").splitlines())
        matches = [case for case in cases if any(member["caseId"] == args.case for member in case["members"])]
        if not matches:
            parser.error(f"case not present in inventory: {args.case}")
        print(json.dumps(matches, indent=2, ensure_ascii=False))
        return
    manifest = v1.read_json(v1.SPEC)
    rows, dataset_audit = v1.audit(manifest)
    raw = v1.read_json(TARGET / "tm-qa01-scanner.json")
    metadata = v1.read_json(TARGET / "tm-opt01a-inputs.json")
    inventory, selection, groups, pairs, details = collect(raw, metadata, rows, manifest)
    expected = {"golden_high_to_ok": 119, "golden_high_to_review": 37, "regression_subset_high_to_ok": 31,
                "frozen_public_high_to_ok": 107, "golden_ok_flagged": 116}
    if selection != expected:
        raise ValueError(f"Historical failure cohort drift: {selection}")
    historical = v1.read_json(v1.SPEC.with_name("observed.json"))["scanner"]
    report = v1.scanner_report(raw, rows, manifest)
    if (report["cohorts"] != historical["cohorts"] or raw["datasetSha256"] != historical["datasetSha256"]
            or raw["catalog"] != historical["catalog"] or raw["ruleset"] != historical["ruleset"]):
        raise ValueError("Scanner history drift")
    primaries, all_causes, fp_tags, fp_rules, finding_states = Counter(), Counter(), Counter(), Counter(), Counter()
    exact_and_fuzzy = 0
    for case in inventory.values():
        observations = case["observations"]
        primaries.update({obs["primary"]["cause"] for obs in observations})
        all_causes.update({(entry["cause"], entry["confidence"]) for obs in observations for entry in [obs["primary"], *obs["secondary"]]})
        for obs in observations:
            if obs["selection"] == "golden_ok_flagged":
                fp_tags.update(obs["fpReviewCategories"])
                rules = {f["rule"] for f in obs["findings"] if f["risk"] in {"HIGH", "MEDIUM"}}
                fp_rules.update(rules)
                exact_and_fuzzy += {"catalog_exact", "catalog_fuzzy"} <= rules
            elif obs["selection"] != "regression_subset_high_to_ok":
                finding_states[obs["findingState"]] += 1
    status = Counter()
    for entry in metadata["register"].values():
        status[entry["status"] or "UNAVAILABLE"] += 1
    coverage = {}
    for cohort in ("golden", "regression_subset", "frozen_public"):
        positives = [item for item in groups[cohort] if item["expected"] in (HIGH, REVIEW)]
        by_presence = Counter(details[key(item)]["catalog"] for item in positives)
        coverage[cohort] = {
            "annotatedMarkCoverage": v1.rate(by_presence["PRESENT"], by_presence["PRESENT"] + by_presence["MISSING_KEY"]),
            "coveredPositiveRecall": v1.rate(sum(item["actual"] in (HIGH, REVIEW) for item in positives
                                                 if details[key(item)]["catalog"] == "PRESENT"), by_presence["PRESENT"]),
            "positiveCatalogPresence": by_presence,
        }
    compare = scorer_comparison(raw, details, groups)
    controls = v1.read_json(TARGET / "tm-opt01a-catalog-controls.json")
    controls["metrics"] = {}
    probe_contract = {
        "Velqorin": HIGH, "Zevra Nulvek Sorqam": HIGH, "Talven Qorvi Jexul Brena": HIGH,
        "Keldavoo": REVIEW, "Plain pottery": OK,
    }
    for arm in ("absent", "covered"):
        controls["metrics"][arm] = metrics([
            {"expected": expected, "actual": LEVEL_NAMES[controls["probes"][f"{arm}/{text}"]["risk"]],
             "completeness": controls["probes"][f"{arm}/{text}"]["completeness"]}
            for text, expected in probe_contract.items()
        ], True)
    summary = {
        "schemaVersion": 1, "baseSha": "b182d777810f6085cab2b7477566232b94c00bae",
        "origin": "Public synthetic fixtures. No authorized runtime catalog or live OCR model used.",
        "datasets": dataset_audit["datasets"], "java": raw["java"],
        "historicalReproduced": True, "ruleset": raw["ruleset"],
        "catalog": {**raw["catalog"], "id": metadata["catalogId"], "statusCounts": status,
                    "withNiceClasses": sum(bool(mark["niceClasses"]) for mark in metadata["register"].values()),
                    "register": metadata["register"]},
        "algorithms": metadata["algorithms"], "scanFields": metadata["scanFields"], "matching": metadata["matching"],
        "configuration": {"scorerActive": metadata["scorerActive"], "watchlist": "empty", "productType": None,
                          "catalogBackend": "in-memory", "printedInHistoricalRecipe": False},
        "requestedObservations": selection, "uniqueFailures": len(inventory), "primaryCauses": primaries,
        "causesIncludingSecondary": {f"{cause}/{confidence}": count for (cause, confidence), count in all_causes.items()},
        "highFailureFindingStatesWithoutMustCatchDuplicates": finding_states,
        "falsePositiveRulePresence": fp_rules, "falsePositiveExactAndFuzzy": exact_and_fuzzy,
        "falsePositiveReviewCategories": {tag: fp_tags[tag] for tag in FP_CATEGORIES}, "coverage": coverage,
        "metrics": {name: metrics(items, "/rule-present/" not in name and "/scenario/" not in name) for name, items in groups.items()},
        "pairedProvidedText": {name: {arm: metrics(items, True) for arm, items in data.items()} for name, data in pairs.items()},
        "scorers": compare, "catalogControls": controls,
    }
    args.out.mkdir(parents=True, exist_ok=True)
    (args.out / INVENTORY).write_text("".join(payload(case) + "\n" for case in inventory.values()), encoding="utf-8", newline="\n")
    (args.out / SUMMARY).write_text(json.dumps(summary, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
                                     encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
