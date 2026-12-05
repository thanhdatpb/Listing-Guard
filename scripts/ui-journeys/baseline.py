"""Orchestration for audit-console-ui.py's journey mode."""
import json
import re
import subprocess
from pathlib import Path
from time import monotonic
from urllib.parse import urlsplit

from playwright.sync_api import Error

import signin
from journeys import App, Blocked, Console, Driver, ROLES, run
from quality import (
    HEURISTICS, PERF_INIT, PERF_READ, PRIMARY,
    axe_violations, baseline_images, capture, error_messages, measure_viewport, write_report,
)


ROOT = Path(__file__).resolve().parents[2]
SEVERITY = {"chặn": 0, "làm chậm": 1, "thẩm mỹ": 2}
QUICK = ("queue", "board", "list", "review", "import")


def relative_url(url):
    parts = urlsplit(url)
    return parts.path + ("?" + parts.query if parts.query else "")


class Audit:
    def __init__(self, args, measure, heights, axe, widths, themes):
        self.args = args
        self.measure = measure
        self.heights = heights
        self.axe = axe
        self.widths = widths
        self.themes = themes
        self.pages = []
        self.issues = {}
        self.messages = error_messages(ROOT)

    def add(self, entry, variant, code, level, detail, target=None, page=None):
        key = (entry["surface"], entry["role"], entry["page"], code, detail, target)
        issue = self.issues.setdefault(key, {
            **{k: entry[k] for k in ("surface", "role", "page")},
            "code": code, "level": level, "detail": detail, "target": target, "occurrences": 0,
        })
        issue["occurrences"] += 1
        if variant.get("image") and not issue.get("image"):
            issue["image"] = variant["image"]
            if target and page:
                issue["targetY"] = page.evaluate("""selector => {
                    try {
                        const el = document.querySelector(selector);
                        return el ? el.getBoundingClientRect().top + scrollY : null;
                    } catch { return null; }
                }""", target)

    def viewport(self, width):
        return {"width": width, "height": self.heights.get(width, 900)}

    def audit(self, page, surface, role, mode, name, status=None):
        entry = {
            "surface": surface, "role": role, "input": mode, "page": name,
            "path": urlsplit(page.url).path, "status": status, "variants": [],
        }
        self.pages.append(entry)
        width_before = page.viewport_size
        scroll = page.evaluate("() => [scrollX, scrollY]")
        try:
            for theme in self.themes:
                page.emulate_media(color_scheme=theme)
                for width in self.widths:
                    measured = measure_viewport(page, self.viewport(width), self.measure)
                    variant = {"width": width, "theme": theme, "overflowPx": measured["wide"],
                               "culprits": measured["culprits"], "containedScroll": measured["scrollers"]}
                    entry["variants"].append(variant)
                    if not self.args.no_shots:
                        path = f"shots/{surface}/{role}/{mode}/{len(self.pages):03d}-{name}-{width}-{theme}.png"
                        capture(page, self.args.out / path)
                        variant["image"] = path
                    if measured["wide"] > 1:
                        self.add(entry, variant, "overflow", "làm chậm", f'{width}px · +{measured["wide"]} px')
                    variant["axe"] = axe_violations(page, self.axe)
                    for violation in variant["axe"]:
                        level = "chặn" if violation["impact"] in {"serious", "critical"} else "làm chậm"
                        self.add(entry, variant, "axe:" + violation["id"], level, violation["help"],
                                 " ".join(violation["nodes"][0]), page)
                    if not self.args.quick and name != "entry-error":
                        for issue in page.evaluate(HEURISTICS, {"messages": self.messages, "primary": PRIMARY}):
                            self.add(entry, variant, issue["code"], issue["level"], issue["detail"], issue.get("target"), page)
        finally:
            page.set_viewport_size(width_before)
            page.emulate_media(color_scheme="light")
            page.evaluate("([x, y]) => window.scrollTo(x, y)", scroll)
        return entry

    def perf(self, browser, options, path, width=1440, slow=False):
        with browser.new_context(**options, viewport=self.viewport(width), color_scheme="light",
                                 is_mobile=slow, has_touch=slow) as context:
            page = context.new_page()
            context.add_init_script(PERF_INIT)
            cdp = context.new_cdp_session(page)
            cdp.send("Network.enable")
            cdp.send("Network.setCacheDisabled", {"cacheDisabled": True})
            if slow:
                cdp.send("Network.emulateNetworkConditions", {
                    "offline": False, "latency": 150, "downloadThroughput": 1_600_000 / 8,
                    "uploadThroughput": 750_000 / 8, "connectionType": "cellular3g",
                })
            requests = []
            page.on("request", lambda request: requests.append(request))
            response = page.goto(path, wait_until="load")
            page.wait_for_timeout(500)
            metrics = page.evaluate(PERF_READ)
            metrics.update(requests=len(requests), status=response.status, width=width,
                           network="Fast 3G" if slow else "normal")
            return metrics


def execute(browser, args, sign_in, measure, heights, pages, axe, widths, themes):
    audit = Audit(args, measure, heights, axe, widths, themes)
    accounts = dict(spec.split("=", 1) for spec in args.role)
    started = monotonic()
    journeys = []
    surfaces = args.surfaces.split(",")
    app_contract = json.loads(args.app_contract.read_text(encoding="utf-8")) if args.app_contract else {}
    if args.app_shell:
        app_contract["shellOnly"] = True
    sessions = {"mouse": {}, "keyboard": {}}
    inputs = (("mouse", args.url, args.log), ("keyboard", args.keyboard_url, args.keyboard_log))
    if args.signin:
        journeys, surfaces = sign_in_journeys(browser, args, audit, accounts, inputs), []
        accounts = {}
    for mode, url, log in inputs:
        if not url:
            continue
        for role, email in accounts.items():
            sessions[mode][role] = {"base_url": url, "locale": "vi-VN",
                                    "storage_state": sign_in(browser, url, log, email),
                                    "bypass_csp": True, "service_workers": "block"}

    # The approval handoff is done in a separate role session and counted outside seller input.
    def approve(surface, mode, path):
        adapter = Console() if surface == "console" else App(app_contract.get("routes"))
        match = re.fullmatch(re.escape(adapter.family_prefix) + r"([0-9a-f-]{36})", path)
        if not match:
            raise Blocked("Không xác định được bộ cần duyệt.")
        with browser.new_context(**sessions[mode]["reviewer"], viewport=audit.viewport(1440)) as context:
            page = context.new_page()
            response = page.goto(f"{adapter.review}/{match[1]}")
            if response.status >= 400:
                raise Blocked(f"Trang bàn giao duyệt trả HTTP {response.status}.")
            selectors = app_contract.get("selectors") if surface == "app" else None
            driver = Driver(page, mode == "keyboard", lambda _: None, selectors)
            driver.click("#review-approve-open")
            driver.click("#review-approve-confirm")
            driver.locate("#notice").wait_for()
            return {"clicks": driver.clicks, "tabs": driver.tabs}

    for role in accounts:
        if args.quick:
            with browser.new_context(**sessions["mouse"][role], viewport=audit.viewport(widths[0])) as context:
                page = context.new_page()
                for name in QUICK:
                    response = page.goto(pages[name], wait_until="load")
                    entry = audit.audit(page, "console", role, "quick", name, response.status)
                    if response.status >= 400:
                        audit.add(entry, {}, "http", "chặn", f"HTTP {response.status}")
            continue
        for surface in surfaces:
            for mode in ("mouse", "keyboard"):
                measured_paths = {}
                run_options = sessions[mode][role]
                handoff = {}
                with browser.new_context(**run_options, viewport=audit.viewport(1440)) as context:
                    context.add_init_script(PERF_INIT)
                    page = context.new_page()
                    page.set_default_timeout(args.timeout * 1000)

                    document_requests = []
                    page.on("request", lambda request: document_requests.append(request))

                    def inspect(name):
                        path = relative_url(page.url)
                        live = page.evaluate(PERF_READ)
                        latest_navigation = max((n for n, r in enumerate(document_requests)
                                                 if r.is_navigation_request() and r.frame == page.main_frame), default=0)
                        live.update(requests=len(document_requests) - latest_navigation,
                                    width=1440, network="normal", source="journey")
                        entry = audit.audit(page, surface, role, mode, name)
                        entry["perf"] = live
                        measured_paths.setdefault(path, []).append(entry)

                    def handoff_approval(path):
                        handoff.update(approve(surface, mode, path))

                    row = run(page, surface, role, mode, args.workbook, inspect,
                              handoff_approval if role == "seller" else None,
                              app_contract if surface == "app" else None)
                    if handoff:
                        row["reviewerHandoff"] = handoff
                    journeys.append(row)
                    if row["status"] == "bị chặn":
                        entry = audit.pages[-1]
                        audit.add(entry, entry["variants"][0], "journey-blocked", "chặn",
                                  f"{mode}: {row['reason']}")
                    print(surface, role, mode, row["status"], row["reason"], flush=True)
                for path, entries in measured_paths.items():
                    if entries[0]["page"] not in {"import-preview", "entry-error"}:
                        try:
                            perf = audit.perf(browser, run_options, path)
                            if perf["status"] < 400:
                                for entry in entries:
                                    entry["coldPerf"] = perf
                        except Error:
                            pass  # The live sample has already been retained.
                    if role == "owner" and mode == "mouse" and any(e["page"] == "risk-overview" for e in entries):
                        mobile_perf = audit.perf(browser, run_options, path, width=390, slow=True)
                        for entry in entries:
                            entry["mobilePerf"] = mobile_perf

    issues = prioritize(audit.issues.values(), journeys, audit.pages)
    report = {
        "schemaVersion": 1,
        "revision": subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
        "flags": dict(flag.split("=", 1) for flag in args.flag),
        "seconds": monotonic() - started,
        "journeys": journeys, "issues": issues, "pages": audit.pages,
    }
    if args.baseline:
        baseline_images(args.out, issues, ROOT / "docs/images/ux/ux0")
    write_report(args.out, report)
    if args.baseline:
        folder = ROOT / "docs/ui-baseline"
        folder.mkdir(parents=True, exist_ok=True)
        for extension in ("md", "json"):
            (folder / f"{args.out.name}.{extension}").write_bytes(
                (args.out / f"report.{extension}").read_bytes())
    return int(any(issue["level"] == "chặn" or issue["code"] == "overflow" for issue in issues))


def sign_in_journeys(browser, args, audit, accounts, inputs):
    """UX-7: the way in, by mouse and by keyboard, each on its own fixture. The first account of --role signs in."""
    email = next(iter(accounts.values()))
    rows = []
    for scenario in signin.ORDER:
        for mode, url, log in inputs:
            if not url or (scenario == "nojs" and mode == "keyboard"):
                continue
            options = {"base_url": url, "locale": "vi-VN", "bypass_csp": True, "service_workers": "block"}
            row = signin.run(browser, options, scenario, mode, log, email, audit)
            rows.append(row)
            if row["status"] == "bị chặn":
                entry = audit.pages[-1]
                audit.add(entry, entry["variants"][0], "journey-blocked", "chặn", f"{mode}: {row['reason']}")
            print("signin", scenario, mode, row["status"], row["reason"], flush=True)
    return rows


def prioritize(issues, journeys, pages=()):
    issues = list(issues)
    for row in journeys:
        if row["input"] != "keyboard" or row["tabs"] <= 100:
            continue
        evidence = next((page for page in pages if page["input"] == "keyboard" and
                         page["surface"] == row["surface"] and page["role"] == row["role"] and
                         page["page"] == "bulk-preview"), None)
        if evidence is None:
            continue
        issue = {key: evidence[key] for key in ("surface", "role", "page")}
        issue.update(code="many-tabs", level="làm chậm", detail=f"{row['tabs']} Tab trong hành trình",
                     target=None, occurrences=1)
        if evidence["variants"][0].get("image"):
            issue["image"] = evidence["variants"][0]["image"]
        issues.append(issue)
    unavailable = {(row["surface"], row["role"]) for row in journeys if row["status"] == "chưa có"}
    accessible = {(row["surface"], row["role"]) for row in journeys if row["status"] != "chưa có"}
    unavailable -= accessible
    found = {}
    for raw in issues:
        if raw["page"] == "entry-error" and (raw["surface"], raw["role"]) in unavailable:
            continue
        issue = dict(raw)
        if issue["code"] == "journey-blocked":
            detail = issue["detail"]
            if detail.startswith(("mouse: ", "keyboard: ")):
                issue["detail"] = detail.split(": ", 1)[1]
        key = tuple(issue[k] for k in ("surface", "role", "page", "code", "detail", "target"))
        if key in found:
            found[key]["occurrences"] += issue["occurrences"]
        else:
            found[key] = issue
    return sorted(found.values(), key=lambda issue: (
        SEVERITY[issue["level"]], issue["code"] not in {"journey-blocked", "many-tabs"},
        -issue["occurrences"], issue["surface"], issue["role"], issue["page"], issue["code"], issue["detail"]))


def validate(parser, args):
    if not args.out or not args.log or not args.role:
        parser.error("--log, --out and --role are required")
    roles = []
    for spec in args.role:
        role, _, email = spec.partition("=")
        if not re.fullmatch(r"[a-z][a-z0-9-]*", role) or not re.fullmatch(r"[\w.+-]+@example\.test", email):
            parser.error("--role must use NAME=EMAIL and a synthetic @example.test account")
        roles.append(role)
    if len(roles) != len(set(roles)):
        parser.error("duplicate roles")
    if not (args.journeys or args.quick or args.signin):
        if args.baseline:
            parser.error("--baseline requires --journeys")
        return
    if any(not key or not separator for key, separator, _ in (flag.partition("=") for flag in args.flag)):
        parser.error("--flag must use NAME=VALUE")
    if not args.axe:
        parser.error("--axe is required")
    if args.signin:
        if len(roles) != 1 or not args.keyboard_url or not args.keyboard_log or args.keyboard_url == args.url:
            parser.error("--signin needs one account and --keyboard-url and --keyboard-log for an independent fixture")
    if args.quick:
        if len(roles) != 1:
            parser.error("--quick needs one account with access to all five pages")
        args.widths, args.themes, args.no_shots = "1440,390", "light", True
    if args.journeys:
        if not args.keyboard_url or not args.keyboard_log or args.keyboard_url == args.url:
            parser.error("--journeys needs --keyboard-url and --keyboard-log for an independent fixture")
        if set(roles) != set(ROLES):
            parser.error("--journeys requires seller, reviewer, lead and owner")
        if not args.workbook or args.workbook.suffix.lower() != ".xlsm" or not args.workbook.is_file():
            parser.error("--journeys needs a synthetic --workbook .xlsm")
        if any(s not in {"console", "app"} for s in args.surfaces.split(",")):
            parser.error("--surfaces must be console, app, or console,app")
    if args.baseline and (args.no_shots or not re.fullmatch(r"\d{4}-\d{2}-\d{2}", args.out.name)):
        parser.error("--baseline requires screenshots and a YYYY-MM-DD output directory")
