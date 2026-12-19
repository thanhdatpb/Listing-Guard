#!/usr/bin/env python3
"""Take the main Console pages in both color schemes, and compare two takes (ADR-065: "the look does not change").

Two steps, run against two servers that share one database (the build before the change and the build after it):

    python3 scripts/compare-console-styles.py capture --url http://localhost:8099 --log server-8099.log --out /tmp/shots/before [--styles]
    python3 scripts/compare-console-styles.py capture --url http://localhost:8098 --log server-8098.log --out /tmp/shots/after  [--styles]
    python3 scripts/compare-console-styles.py compare --before /tmp/shots/before --after /tmp/shots/after [--pages home,workspace]

`capture` signs in the way a person does in the development profile (the magic link is written to the server log: "Development sign-in link"), for
the e-mail of --email (default perf-admin@example.test, made by scripts/seed-perf-data.sh), opens every page for each color scheme, and saves a PNG
(a full page at 1280 px) and, with --styles, the computed style of every element of the page (one line of properties per element, keyed by its
place in the page) as JSON. `compare` lists, for each page and scheme, how many pixels differ and, when both takes have styles, which elements
differ in which property; it exits with 1 when something differs, so the same command can be the check of a refactoring that must not change a pixel.

The pages are the ones a seller or a manager uses every day. A page a build does not have (the workspace is off, a path is gone) is skipped and said.
Needs Playwright (pip install playwright pillow in the session, never in the repository) and LG_CHROMIUM_PATH when Playwright's own Chromium is
not downloaded. The e-mail, the sign-in link and every cookie stay on this machine; nothing is sent anywhere but to the URL you pass.
"""

import argparse
import json
import os
import re
import sys
import time
from pathlib import Path

VIEWPORT = {"width": 1280, "height": 820}
MAX_HEIGHT = 4000
SCHEMES = ("light", "dark")

# name, path (None: the first listing of the list page). Every page is read only.
PAGES = [
    ("home", "/console"),
    ("workspace", "/console/workspace"),
    ("workspace-search", "/console/workspace?q=amber+mug"),
    ("workspace-filtered", "/console/workspace?status=READY_TO_EXPORT&marketplace=AMAZON"),
    ("workspace-detail", None),
    ("workspace-accounts", "/console/workspace/accounts"),
    ("workspace-import", "/console/workspace/import"),
    ("workspace-new", "/console/workspace/new"),
    ("workspace-export", "/console/workspace/export"),
    ("check", "/console/check"),
    ("bulk", "/console/bulk"),
    ("history", "/console/history"),
    ("reaudit", "/console/reaudit"),
    ("watchlist", "/console/watchlist"),
    ("stats", "/console/stats"),
    ("api-keys", "/console/api-keys"),
    ("explain", "/console/explain"),
]

# What the computed style script returns for each element: its place and all properties of its computed style.
STYLE_SCRIPT = """
() => {
  const out = {};
  const walk = (el, path) => {
    const cs = getComputedStyle(el);
    const props = {};
    for (const p of cs) { props[p] = cs.getPropertyValue(p); }
    out[path] = props;
    let i = 0;
    for (const child of el.children) { walk(child, path + '/' + child.tagName.toLowerCase() + '[' + (i++) + ']'); }
  };
  walk(document.documentElement, 'html');
  return out;
}
"""

# Time-dependent text that is not a style change (a clock in a page), kept out of the pictures: nothing here yet, listed for the day one is needed.
HIDE_CSS = "*, *::before, *::after { animation: none !important; transition: none !important; caret-color: transparent !important; }"


def launch(playwright):
    path = os.environ.get("LG_CHROMIUM_PATH")
    return playwright.chromium.launch(executable_path=path, args=["--no-sandbox"]) if path else playwright.chromium.launch(args=["--no-sandbox"])


def sign_in(page, base, log, email):
    before = Path(log).read_text(errors="replace") if Path(log).exists() else ""
    page.goto(base + "/login/forgot", wait_until="domcontentloaded")
    page.fill("#email", email)
    page.click("button[type=submit]")
    link = None
    deadline = time.time() + 20
    while time.time() < deadline and link is None:
        text = Path(log).read_text(errors="replace")
        found = re.findall(r"Development sign-in link: (\S+)", text[len(before):])
        if found:
            link = found[-1]
        else:
            time.sleep(0.3)
    if link is None:
        raise SystemExit("no sign-in link in the server log: is the server on the dev profile with the magic-link sign-in?")
    page.goto(link, wait_until="domcontentloaded")
    page.fill("input[name=password]", "synthetic-password-1")
    page.fill("input[name=confirm]", "synthetic-password-1")
    page.click("form[action$='/login/verify'] button[type=submit]")
    page.wait_for_url(re.compile(r".*/console/?$"))


def first_listing_path(page, base):
    page.goto(base + "/console/workspace", wait_until="domcontentloaded")
    link = page.locator("#workspace-table tbody tr td.lg-sku a").first
    if link.count() == 0:
        return None
    return link.get_attribute("href")


def capture(args):
    from playwright.sync_api import sync_playwright

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    base = args.url.rstrip("/")
    wanted = set(args.pages.split(",")) if args.pages else None
    manifest = {"pages": {}}
    with sync_playwright() as playwright:
        browser = launch(playwright)
        context = browser.new_context(viewport=VIEWPORT, locale="en-US", timezone_id="UTC")
        page = context.new_page()
        if args.css:
            body = Path(args.css).read_text()
            page.route("**/brand/app.css*", lambda route: route.fulfill(status=200, content_type="text/css", body=body))
        sign_in(page, base, args.log, args.email)
        detail = first_listing_path(page, base)
        for name, path in PAGES:
            if wanted and name not in wanted:
                continue
            target = detail if name == "workspace-detail" else path
            if target is None:
                print(f"skip {name}: no listing")
                continue
            for scheme in SCHEMES:
                page.emulate_media(color_scheme=scheme, reduced_motion="reduce")
                response = page.goto(base + target + ("&" if "?" in target else "?") + "lang=en", wait_until="load")
                if response is None or response.status >= 400:
                    print(f"skip {name}: {response.status if response else 'no answer'}")
                    break
                page.add_style_tag(content=HIDE_CSS)
                page.evaluate("document.fonts.ready")
                height = page.evaluate("Math.max(document.documentElement.scrollHeight, (document.querySelector('.app-side') || document.body).scrollHeight)")
                page.set_viewport_size({"width": VIEWPORT["width"], "height": min(max(height, VIEWPORT["height"]), MAX_HEIGHT)})
                page.evaluate("window.scrollTo(0, 0)")
                shot = out / f"{name}-{scheme}.png"
                page.screenshot(path=str(shot), animations="disabled", scale="css")
                page.set_viewport_size(VIEWPORT)
                if args.styles:
                    (out / f"{name}-{scheme}.styles.json").write_text(json.dumps(page.evaluate(STYLE_SCRIPT), sort_keys=True))
                manifest["pages"].setdefault(name, []).append(scheme)
                print(f"took {name} ({scheme})")
        browser.close()
    (out / "manifest.json").write_text(json.dumps(manifest, indent=1))


def compare(args):
    from PIL import Image, ImageChops

    before, after = Path(args.before), Path(args.after)
    wanted = set(args.pages.split(",")) if args.pages else None
    differences = 0
    compared = 0
    for shot in sorted(before.glob("*.png")):
        name = shot.stem
        page_name = name.rsplit("-", 1)[0]
        if wanted and page_name not in wanted:
            continue
        other = after / shot.name
        if not other.exists():
            print(f"MISSING  {name}: not in the second take")
            differences += 1
            continue
        compared += 1
        with Image.open(shot).convert("RGB") as a, Image.open(other).convert("RGB") as b:
            if a.size != b.size:
                print(f"SIZE     {name}: {a.size} -> {b.size}")
                differences += 1
                continue
            diff = ImageChops.difference(a, b)
            box = diff.getbbox()
            if box is None:
                print(f"same     {name}")
                continue
            pixels = sum(diff.convert("L").point(lambda v: 1 if v else 0).histogram()[1:])
            print(f"DIFFERS  {name}: {pixels} pixels, in the box {box}")
            differences += 1
            if args.save_diff:
                Path(args.save_diff).mkdir(parents=True, exist_ok=True)
                diff.point(lambda v: 255 if v else 0).save(Path(args.save_diff) / f"{name}.diff.png")
        a_styles, b_styles = before / f"{name}.styles.json", after / f"{name}.styles.json"
        if a_styles.exists() and b_styles.exists():
            sa, sb = json.loads(a_styles.read_text()), json.loads(b_styles.read_text())
            changed = [p for p in sa if p in sb and sa[p] != sb[p]]
            if set(sa) != set(sb):
                print(f"STRUCT   {name}: {len(sa)} elements -> {len(sb)}")
            for path in changed[: args.max_elements]:
                pa, pb = sa[path], sb[path]
                props = [f"{k}: {pa.get(k)} -> {pb.get(k)}" for k in pa if pa.get(k) != pb.get(k)]
                print(f"  STYLE  {name} {path}: {'; '.join(props[:6])}")
            if changed:
                differences += 1
    print(f"compared {compared} pictures, {differences} with a difference")
    return 1 if differences else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    c = sub.add_parser("capture")
    c.add_argument("--url", required=True)
    c.add_argument("--log", required=True, help="the server log that holds the development sign-in link")
    c.add_argument("--out", required=True)
    c.add_argument("--email", default="perf-admin@example.test")
    c.add_argument("--styles", action="store_true", help="also save the computed style of every element")
    c.add_argument("--pages", help="comma separated page names (default: all)")
    c.add_argument("--css", help="serve this file as /brand/app.css instead of the server's own (to try a sheet without building)")
    d = sub.add_parser("compare")
    d.add_argument("--before", required=True)
    d.add_argument("--after", required=True)
    d.add_argument("--pages")
    d.add_argument("--save-diff", help="a folder for the picture of the changed pixels")
    d.add_argument("--max-elements", type=int, default=20)
    args = parser.parse_args()
    if args.command == "capture":
        capture(args)
        return 0
    return compare(args)


if __name__ == "__main__":
    sys.exit(main())
