#!/usr/bin/env python3
"""Walk every page of the workspace Console of a running local application, per role, and report what a person would trip on (ADR-075).

It signs in with the development magic link (read from the application log), so it needs the `dev` profile, and it refuses any address that is not this machine.
For every page it can reach it: takes a picture at each width and in each theme, measures whether the page scrolls sideways (and which elements make it), counts the
primary buttons, looks for a missing or repeated h1, a table without a caption and a header cell without a scope, and runs axe-core when --axe names a copy of it
(not in the repository: install it outside). The default page sweep only signs in and reads pages. --journeys writes to a synthetic fixture.

    python scripts/audit-console-ui.py --log <api.log> --out <folder outside the repository> \
        --role owner=perf-admin@example.test --role seller=perf-owner-3@example.test [--axe <axe.min.js>] [--no-shots]

The report is <out>/report.json and <out>/report.md; the pictures are <out>/<role>/<page>-<width>-<theme>.png. The exit status is 1 when a page has a serious or
critical axe violation, scrolls sideways or answers with a server error.
"""

import argparse
import json
import os
import re
import sys
import time
from pathlib import Path
from urllib.parse import urlsplit

from playwright.sync_api import sync_playwright

sys.path.insert(0, str(Path(__file__).resolve().parent / "ui-journeys"))
from baseline import execute, validate
from quality import axe_violations, capture, comparisons, measure_viewport

HEIGHTS = {1440: 900, 1280: 820, 1024: 768, 390: 844}
LINK = re.compile(r"Development sign-in link\D*?(https?://\S+)")

# name -> path. A page a role may not open answers 404 and is reported as such, not as a fault.
STATIC_PAGES = {
    "home": "/console?view=home",
    "queue": "/console/workspace/queue",
    "queue-all": "/console/workspace/queue?scope=all",
    "queue-runs": "/console/workspace/queue/runs",
    "board": "/console/workspace/dashboard",
    "board-report": "/console/workspace/dashboard/report",
    "list": "/console/workspace",
    "list-empty": "/console/workspace?q=zz-nothing-matches-this",
    "new": "/console/workspace/new",
    "export": "/console/workspace/export",
    "changes": "/console/workspace/changes",
    "review": "/console/workspace/review",
    "notifications": "/console/workspace/notifications",
    "accounts": "/console/workspace/accounts",
    "import": "/console/workspace/import",
    "audit": "/console/workspace/audit",
    "projects": "/console/projects",
    "project-members": "/console/project-members",
    "project-brands": "/console/project-brands",
    "rule-profile": "/console/rule-profile",
    "watchlist": "/console/watchlist",
    "stats": "/console/stats",
    "report": "/console/report",
    "readiness": "/console/readiness",
    "api-keys": "/console/api-keys",
    "check": "/console/check",
    "bulk": "/console/bulk",
    "check-edit": "/console/check/edit",
    "history": "/console/history",
    "reaudit": "/console/reaudit",
    "explain": "/console/explain",
    "style-guide": "/console/_components",
    "not-found": "/console/workspace/listings/00000000-0000-0000-0000-000000000000",
}

# name -> (the page that links to it, a pattern of the link)
LINKED_PAGES = {
    "family": ("/console/workspace?q=PERF-BIG", r"/console/workspace/families/[0-9a-f-]{36}$"),
    "listing": ("/console/workspace?marketplace=ETSY", r"/console/(?:workspace/listings|workbench)/[0-9a-f-]{36}$"),
    "project": ("/console/projects", r"/console/projects/[0-9a-f-]{36}$"),
    "template-requirements": ("/console/workspace/accounts", r"/console/workspace/templates/[0-9a-f-]{36}/requirements$"),
    "review-set": ("/console/workspace/review", r"/console/workspace/review/[0-9a-f-]{36}$"),
    "queue-run": ("/console/workspace/queue/runs", r"/console/workspace/queue/runs/[0-9a-f-]{36}$"),
}
DERIVED_PAGES = {"family": {"family-history": "/history", "family-add-children": "/add-children", "family-customize": "/customize"},
                 "listing": {"listing-history": "/history", "listing-edit": "/edit"},
                 "project": {"sku-patterns": "/sku-patterns"}}

MEASURE = r"""() => {
  const root = document.documentElement;
  const wide = root.scrollWidth - root.clientWidth;
  const culprits = [];
  if (wide > 1) {
    for (const el of document.querySelectorAll('body *')) {
      const box = el.getBoundingClientRect();
      if (box.right > root.clientWidth + 1 && box.width > 0) {
        let held = false;
        for (let up = el.parentElement; up && up !== document.body; up = up.parentElement) {
          if (/(auto|scroll|hidden|clip)/.test(getComputedStyle(up).overflowX)) { held = true; break; }
        }
        if (!held) culprits.push(el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + (typeof el.className === 'string' && el.className ? '.' + el.className.trim().split(/\s+/).join('.') : ''));
        if (culprits.length >= 6) break;
      }
    }
  }
  const visible = (el) => el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden';
  return {
    wide, culprits,
    scrollers: [...document.querySelectorAll('main *')].filter(el => visible(el)
      && el.clientWidth > 0 && el.scrollWidth > el.clientWidth + 1
      && /^(auto|scroll)$/.test(getComputedStyle(el).overflowX))
      .map(el => ({target: el.id ? '#' + el.id : el.className, px: el.scrollWidth - el.clientWidth})),
    h1: [...document.querySelectorAll('h1')].filter(visible).length,
    title: document.title,
    primary: [...document.querySelectorAll('main .lg-btn--primary')].filter(visible).map((el) => el.textContent.trim()),
    tablesWithoutCaption: [...document.querySelectorAll('main table')].filter((t) => !t.querySelector('caption') && !t.getAttribute('aria-label') && !t.getAttribute('aria-labelledby')).length,
    headersWithoutScope: document.querySelectorAll('main th:not([scope])').length,
    skip: !!document.querySelector('a.app-skip[href="#main"]') && !!document.getElementById('main'),
    text: document.body.innerText,
  };
}"""


def sign_in(browser, base, log, email, state_file=None):
    context = browser.new_context(base_url=base, locale="vi-VN")
    page = context.new_page()
    seen = len(log.read_text(encoding="utf-8", errors="replace"))
    page.goto("/login/forgot")
    page.fill("input[name=email]", email)
    page.locator("form:has(input[name=email]) button[type=submit]").click()
    link = None
    for _ in range(60):
        found = LINK.findall(log.read_text(encoding="utf-8", errors="replace")[seen:])
        if found:
            link = found[-1]
            break
        time.sleep(0.5)
    if not link:
        raise SystemExit("no sign-in link in the log (the limit is 5 links per e-mail in 15 minutes)")
    parts = urlsplit(link)
    page.goto(parts.path + "?" + parts.query)
    page.fill("input[name=password]", "synthetic-password-1")
    page.fill("input[name=confirm]", "synthetic-password-1")
    page.locator("form[action$='/login/verify'] button[type=submit]").click()
    page.wait_for_load_state("load")
    storage = context.storage_state(path=str(state_file) if state_file else None)
    context.close()
    return storage


def discover(page, source, pattern):
    response = page.goto(source, wait_until="domcontentloaded")
    if response is None or not response.ok:
        return None
    for href in page.eval_on_selector_all("main a[href]", "els => els.map(e => e.getAttribute('href'))"):
        path = href.split("?")[0].split("#")[0]
        if re.search(pattern, path):
            return path
    return None


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--url", default="http://127.0.0.1:8099")
    parser.add_argument("--log", type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--role", action="append", metavar="NAME=EMAIL")
    parser.add_argument("--axe", type=Path)
    parser.add_argument("--widths", default="1440,1280,1024,390")
    parser.add_argument("--themes", default="light,dark")
    parser.add_argument("--only", help="comma-separated page names")
    parser.add_argument("--no-shots", action="store_true")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--journeys", action="store_true", help="run the four synthetic role scenarios")
    mode.add_argument("--quick", action="store_true", help="axe and overflow on five Console pages")
    mode.add_argument("--signin", action="store_true", help="run the sign-in journeys of UX-7")
    mode.add_argument("--compare", type=Path, nargs=2, metavar=("BEFORE", "AFTER"))
    parser.add_argument("--surfaces", default="console,app")
    parser.add_argument("--workbook", type=Path)
    parser.add_argument("--app-shell", action="store_true", help="measure the FE-0 app shell and its classic links")
    parser.add_argument("--app-contract", type=Path, help="React route and selector overrides (JSON)")
    parser.add_argument("--keyboard-url")
    parser.add_argument("--keyboard-log", type=Path)
    parser.add_argument("--flag", action="append", default=[], metavar="NAME=VALUE")
    parser.add_argument("--baseline", action="store_true", help="write dated baseline artifacts to docs/")
    parser.add_argument("--timeout", type=int, default=10)
    args = parser.parse_args()
    if args.compare:
        reports = [json.loads(path.read_text(encoding="utf-8")) for path in args.compare]
        print("\n".join(comparisons(*reports)))
        return 0
    validate(parser, args)
    if any(urlsplit(url).hostname not in {"127.0.0.1", "::1", "localhost"}
           for url in (args.url, args.keyboard_url) if url):
        raise SystemExit("only an application on this machine")
    widths = [int(w) for w in args.widths.split(",")]
    themes = args.themes.split(",")
    only = set(args.only.split(",")) if args.only else None
    args.out.mkdir(parents=True, exist_ok=True)
    axe = args.axe.read_text(encoding="utf-8") if args.axe else None
    results = []

    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(executable_path=os.environ.get("LG_CHROMIUM_PATH"))
        if args.journeys or args.quick or args.signin:
            return execute(browser, args, sign_in, MEASURE, HEIGHTS, STATIC_PAGES, axe, widths, themes)
        for spec in args.role:
            role, email = spec.split("=", 1)
            state = args.out / f"state-{role}.json"
            if not state.exists():
                sign_in(browser, args.url, args.log, email, state)
            context = browser.new_context(base_url=args.url, locale="vi-VN", storage_state=str(state), bypass_csp=True)
            page = context.new_page()
            errors = []
            page.on("console", lambda m: errors.append(m.text) if m.type == "error" else None)
            page.on("pageerror", lambda e: errors.append(str(e)))
            pages = dict(STATIC_PAGES)
            for name, (source, pattern) in LINKED_PAGES.items():
                found = discover(page, source, pattern)
                if found:
                    if name == "listing" and found.startswith("/console/workbench/"):
                        pages["workbench"] = found
                        found = found.replace("/console/workbench/", "/console/workspace/listings/")
                    pages[name] = found
                    for extra, suffix in DERIVED_PAGES.get(name, {}).items():
                        pages[extra] = found + suffix
            folder = args.out / role
            folder.mkdir(exist_ok=True)
            for name, path in pages.items():
                if only and name not in only:
                    continue
                entry = {"role": role, "page": name, "path": path, "axe": [], "overflow": {}}
                for theme in themes:
                    page.emulate_media(color_scheme=theme)
                    page.set_viewport_size({"width": widths[0], "height": HEIGHTS.get(widths[0], 900)})
                    errors.clear()
                    response = page.goto(path, wait_until="load")
                    entry["status"] = response.status if response else 0
                    entry["finalPath"] = urlsplit(page.url).path
                    page.wait_for_timeout(250)
                    for width in widths:
                        viewport = {"width": width, "height": HEIGHTS.get(width, 900)}
                        measured = measure_viewport(page, viewport, MEASURE)
                        if theme == themes[0]:
                            if measured["wide"] > 1:
                                entry["overflow"][str(width)] = {"px": measured["wide"], "culprits": measured["culprits"]}
                            if width == widths[0]:
                                for key in ("h1", "title", "primary", "tablesWithoutCaption", "headersWithoutScope", "skip"):
                                    entry[key] = measured[key]
                                (folder / f"{name}.txt").write_text(measured["text"], encoding="utf-8")
                        if not args.no_shots:
                            capture(page, folder / f"{name}-{width}-{theme}.png")
                    if axe and entry["status"] < 500:
                        for width in (widths[0], widths[-1]):
                            page.set_viewport_size({"width": width, "height": HEIGHTS.get(width, 900)})
                            # the page marks a table that scrolls as reachable by keyboard when the window changes: give it the moment a person would
                            page.wait_for_timeout(300)
                            for violation in axe_violations(page, axe, best_practice=True):
                                nodes = violation["nodes"]
                                violation.update(theme=theme, width=width, count=len(nodes),
                                                 nodes=[" ".join(target) for target in nodes[:4]])
                                entry["axe"].append(violation)
                    if errors:
                        entry.setdefault("consoleErrors", []).extend(sorted(set(errors)))
                results.append(entry)
                print(role, name, entry["status"], "overflow" if entry["overflow"] else "", len(entry["axe"]), flush=True)
            context.close()
        browser.close()

    (args.out / "report.json").write_text(json.dumps(results, ensure_ascii=False, indent=1), encoding="utf-8")
    lines = ["| role | page | status | sideways scroll (px) | axe serious/critical | axe other | primary buttons | tables without caption | th without scope |",
             "| --- | --- | --- | --- | --- | --- | --- | --- | --- |"]
    bad = False
    for e in results:
        severe = sorted({v["id"] for v in e["axe"] if v["impact"] in ("serious", "critical")})
        other = sorted({v["id"] for v in e["axe"] if v["impact"] not in ("serious", "critical")})
        wide = ", ".join(f"{w}: {o['px']}" for w, o in e["overflow"].items())
        bad = bad or bool(severe) or bool(wide) or e.get("status", 0) >= 500
        lines.append(f"| {e['role']} | {e['page']} | {e.get('status')} | {wide} | {', '.join(severe)} | {', '.join(other)} | {len(e.get('primary', []))} |"
                     f" {e.get('tablesWithoutCaption', '')} | {e.get('headersWithoutScope', '')} |")
    (args.out / "report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
