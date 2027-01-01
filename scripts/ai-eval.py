#!/usr/bin/env python3
"""Run the tests of eval/ai/manifest.json and report per track, gate and scenario (AI-EVAL02).

python scripts/ai-eval.py                  run the named tests (needs Docker, as ./mvnw verify does), then report
python scripts/ai-eval.py --reports-only   report from the surefire reports already there, after a verify

The report is api/target/eval-ai/report.json and report.md. PASS: every named test passed. PARTIAL: every test that ran passed,
and something of the entry is blocked or not present. A test without a report is NOT_RUN and a test of a package that is not
merged is NOT_PRESENT: neither counts as a pass. NO-GO: the tests passed and the entry says that what they measured must not be
enabled. A kind of evaluation takes the tests of the tracks that name it; one that no track names is BLOCKED (AI-QA03).
"""
import argparse
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SECTIONS = ("tracks", "gates", "scenarios")
RANK = {"PASS": 0, "NOT_RUN": 1, "FAIL": 2}


def sources(root):
    return {path.stem: path for path in root.glob("*/src/test/java/**/*.java")}


def declared(ref, files):
    """A test method that runs: annotated @Test or @ParameterizedTest right before it, and not @Disabled, itself or its class."""
    name, method = ref.split("#")
    if name not in files:
        return False
    source = re.sub(r"(?m)^[ \t]*/\*[\s\S]*?\*/", "", files[name].read_text(encoding="utf-8"))
    if re.search(r"(?m)^@Disabled", source):
        return False
    for block in re.split(r"\n[ \t]*\n", source):
        if re.search(rf"(?m)^(?![ \t]*//).*\bvoid {method}\(", block):
            return (re.search(r"(?m)^[ \t]*@(Test|ParameterizedTest)\b", block) is not None
                    and re.search(r"(?m)^[ \t]*@Disabled", block) is None)
    return False


def newest_input(root):
    """When a file that git does not ignore last changed, or now if one was deleted and that is not committed: a surefire report
    older than that says nothing about it. What the build writes is ignored by git."""
    def listed(*command):
        out = subprocess.run(["git", "-C", str(root), *command], capture_output=True, check=True).stdout
        return [name for name in out.decode("utf-8").split("\0") if name]

    if listed("diff", "-z", "--name-only", "--diff-filter=D", "HEAD"):
        return time.time()
    files = (root / name for name in listed("ls-files", "-z", "--cached", "--others", "--exclude-standard"))
    return max((os.stat(path).st_mtime for path in files if path.is_file()), default=0.0)


def outcomes(root, since=0.0):
    """(test class, method) -> PASS, NOT_RUN (skipped) or FAIL: the worst of its invocations in the reports not older than since."""
    found = {}
    for report in root.glob("*/target/surefire-reports/TEST-*.xml"):
        if report.stat().st_mtime < since:
            continue
        for case in ET.parse(report).getroot().iter("testcase"):
            key = (case.get("classname", "").rsplit(".", 1)[-1], case.get("name", "").split("(")[0].split("[")[0])
            status = ("FAIL" if case.find("failure") is not None or case.find("error") is not None
                      else "NOT_RUN" if case.find("skipped") is not None else "PASS")
            if RANK[status] >= RANK[found.get(key, "PASS")]:
                found[key] = status
    return found


def refs_of(entry, files):
    """The tests of an entry that exist today, and the pending ones that do not, by task."""
    tests, missing = list(entry.get("tests", [])), {}
    for task, pending in entry.get("pending", {}).items():
        tests += [ref for ref in pending if declared(ref, files)]
        absent = [ref for ref in pending if not declared(ref, files)]
        if absent:
            missing[task] = absent
    return tests, missing


def evaluate(manifest, root, since=0.0):
    files, found = sources(root), outcomes(root, since)
    report = {"datasetVersion": manifest["datasetVersion"], "note": manifest["note"]}
    for section in SECTIONS:
        rows = []
        for entry in manifest[section]:
            tests, missing = refs_of(entry, files)
            results = {ref: found.get(tuple(ref.split("#")), "NOT_RUN") for ref in tests}
            status = max(results.values(), key=RANK.get, default="NOT_PRESENT")
            if status == "PASS" and (missing or entry.get("blocked")):
                status = "PARTIAL"
            if status in ("PASS", "PARTIAL") and entry.get("noGo"):
                status = "NO-GO"
            rows.append({"id": entry["id"], "title": entry.get("title", entry["id"]), "status": status, "tests": results,
                         "notPresent": missing, "limits": entry.get("limits", []),
                         "blocked": entry.get("blocked", []) + ([entry["noGo"]] if entry.get("noGo") else [])})
        report[section] = rows
    report["kinds"] = [kind_row(kind, manifest["tracks"], report["tracks"]) for kind in manifest.get("kinds", [])]
    return report


def kind_row(kind, tracks, rows):
    """One of the kinds of evaluation: the results of the tracks that name it, so that a kind nothing measures cannot pass."""
    named = [row for track, row in zip(tracks, rows) if kind["id"] in track.get("kinds", [])]
    results = {ref: status for row in named for ref, status in row["tests"].items()}
    status = max(results.values(), key=RANK.get, default="BLOCKED")
    if status == "PASS" and kind.get("blocked"):
        status = "PARTIAL"
    return {"id": kind["id"], "title": kind["title"], "status": status, "tracks": [row["id"] for row in named], "tests": results,
            "blocked": kind.get("blocked", [])}


def markdown(report):
    lines = [f"# AI evaluation {report['datasetVersion']}", "", report["note"], ""]
    lines += ["## Kinds of evaluation", "", "| Kind | Status | Passed | Tracks |", "| --- | --- | --- | --- |"]
    for row in report["kinds"]:
        passed = sum(status == "PASS" for status in row["tests"].values())
        lines.append(f"| {row['title']} | {row['status']} | {passed}/{len(row['tests'])} | {', '.join(row['tracks'])} |")
    lines.append("")
    for section in SECTIONS:
        lines += [f"## {section.capitalize()}", "", "| Id | Status | Passed | Not present |", "| --- | --- | --- | --- |"]
        for row in report[section]:
            passed = sum(status == "PASS" for status in row["tests"].values())
            lines.append(f"| {row['id']} | {row['status']} | {passed}/{len(row['tests'])} | {', '.join(row['notPresent'])} |")
        lines.append("")
    lines += ["## Limits, blocked and unverified", ""]
    for row in report["kinds"]:
        lines += [f"- {row['id']}: BLOCKED or UNVERIFIED. {text}" for text in row["blocked"]]
    for row in report["tracks"] + report["gates"]:
        lines += [f"- {row['id']}: {text}" for text in row["limits"]]
        lines += [f"- {row['id']}: BLOCKED or UNVERIFIED. {text}" for text in row["blocked"]]
    return "\n".join(lines) + "\n"


def run(manifest, root):
    files = sources(root)
    classes = {}
    for section in SECTIONS:
        for entry in manifest[section]:
            for ref in refs_of(entry, files)[0]:
                name, method = ref.split("#")
                classes.setdefault(name, set()).add(method)
    for name in classes:  # a report of an earlier run must not stand for this one
        for old in root.glob(f"*/target/surefire-reports/TEST-*.{name}.xml"):
            old.unlink()
    tests = ",".join(f"{name}#{'+'.join(sorted(methods))}" for name, methods in sorted(classes.items()))
    mvnw = str(root / ("mvnw.cmd" if sys.platform == "win32" else "mvnw"))
    # tm.risk02: the missed-risk study runs only on request, and this is one
    return subprocess.run([mvnw, "-B", "-pl", "api,contract-tools", "-am", "test", "-Dskip.web=true", "-Dtm.risk02=true",
                           f"-Dtest={tests}", "-Dsurefire.failIfNoSpecifiedTests=false", "-Dmaven.test.failure.ignore=true"],
                          cwd=root).returncode


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--reports-only", action="store_true", help="report from the surefire reports already there")
    args = parser.parse_args()
    manifest = json.loads((ROOT / "eval" / "ai" / "manifest.json").read_text(encoding="utf-8"))
    code = 0 if args.reports_only else run(manifest, ROOT)
    # a full run removed the old reports of its tests; reports of an earlier verify must be newer than what they test
    report = evaluate(manifest, ROOT, newest_input(ROOT) if args.reports_only else 0.0)
    out = ROOT / "api" / "target" / "eval-ai"
    out.mkdir(parents=True, exist_ok=True)
    (out / "report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    (out / "report.md").write_text(markdown(report), encoding="utf-8")
    bad = [f"{section}/{row['id']} {row['status']}" for section in SECTIONS for row in report[section]
           if row["status"] in ("FAIL", "NOT_RUN")]
    statuses = [row["status"] for section in (*SECTIONS, "kinds") for row in report[section]]
    open_ = ", ".join(f"{statuses.count(status)} {status}" for status in ("PARTIAL", "BLOCKED", "NO-GO"))
    print("\n".join(bad) or f"no present test failed or was left out; entries: {open_}")
    print(f"report: {out / 'report.md'}")
    return code or (1 if bad else 0)


if __name__ == "__main__":
    sys.exit(main())
