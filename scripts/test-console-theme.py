"""Verify that light and dark follow the system, and print, with real assets on an offline Chromium fixture; and the loading of a native form."""
import os
from pathlib import Path
from urllib.parse import urlparse

from playwright.sync_api import expect, sync_playwright

STATIC = Path(__file__).resolve().parents[1] / "api" / "src" / "main" / "resources" / "static"
# /brand/app.css is the files of console/css joined in this order (ConsoleStyleBundle)
SHEETS = ("layers", "base", "layout", "components", "library", "utilities")
FIXTURE = """<!doctype html><html lang="en"><head>
<meta name="theme-color" content="light" media="(prefers-color-scheme: light)">
<meta name="theme-color" content="dark" media="(prefers-color-scheme: dark)">
<link rel="stylesheet" href="/brand/tokens.css">
<link rel="stylesheet" href="/brand/app.css">
<script defer src="/brand/console-interactions.js"></script></head><body>
<p id="console-working" hidden>Working…</p>
<p id="console-request-error" hidden>Check your connection and try again.</p>
<form id="fixture-form" data-console-submit action="/" method="post" target="transport">
<input name="payload" value="sample">
<button type="submit" name="choice" value="saved">Save</button></form><button form="fixture-form" type="submit">Recheck</button><iframe name="transport" hidden></iframe>
</body></html>"""


def main():
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(executable_path=os.environ.get("LG_CHROMIUM_PATH"))
        context = browser.new_context(color_scheme="dark")
        payloads = []

        def respond(route):
            path = urlparse(route.request.url).path
            if path == "/":
                if route.request.method == "POST":
                    payloads.append(route.request.post_data)
                    route.fulfill(body="done")
                else:
                    route.fulfill(content_type="text/html; charset=utf-8", body=FIXTURE)
                return
            if path == "/brand/app.css":
                sheets = (STATIC / "console" / "css" / f"{name}.css" for name in SHEETS)
                route.fulfill(content_type="text/css", body=chr(10).join(sheet.read_text(encoding="utf-8") for sheet in sheets))
                return
            assets = {"/brand/tokens.css", "/brand/console-interactions.js"}
            if path in assets:
                route.fulfill(path=str(STATIC / path.lstrip("/")))
            else:
                route.abort()

        context.route("**/*", respond)
        page = context.new_page()
        page.goto("http://fixture.test/")
        background = lambda: page.locator("body").evaluate("(body) => getComputedStyle(body).backgroundColor")
        # --surface-0 of each scheme; a choice stored by an earlier version has no effect
        assert background() == "rgb(17, 18, 20)", background()
        page.evaluate("localStorage.setItem('listing-guard.console.theme', 'light')")
        page.reload()
        assert background() == "rgb(17, 18, 20)", background()
        page.emulate_media(color_scheme="light")
        assert background() == "rgb(247, 247, 245)", background()
        page.emulate_media(media="print", color_scheme="dark")
        assert background() == "rgb(247, 247, 245)", background()
        page.emulate_media(media="screen", color_scheme="dark")
        assert background() == "rgb(17, 18, 20)", background()

        page.get_by_role("button", name="Save").click()
        expect(page.locator("form")).to_have_attribute("aria-busy", "true")
        expect(page.get_by_role("button", name="Save")).to_be_disabled()
        expect(page.get_by_role("button", name="Recheck")).to_be_disabled()
        expect(page.get_by_role("status")).to_have_text("Working…")
        assert payloads == ["payload=sample&choice=saved"], payloads
        page.evaluate("window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true }))")
        expect(page.get_by_role("button", name="Save")).to_be_enabled()
        expect(page.get_by_role("status")).to_have_count(0)
        page.evaluate("""() => {
            window.fixtureXHR = Object.assign(new EventTarget(), {status: 200});
            document.dispatchEvent(new CustomEvent('htmx:beforeRequest', {cancelable: true, detail: {
                elt: document.querySelector('form button'), xhr: window.fixtureXHR, requestConfig: {verb: 'post'}
            }}));
        }""")
        expect(page.get_by_role("status")).to_have_text("Working…")
        expect(page.get_by_role("button", name="Save")).to_be_disabled()
        expect(page.get_by_role("button", name="Recheck")).to_be_disabled()
        page.evaluate("window.fixtureXHR.dispatchEvent(new Event('loadend'))")
        expect(page.get_by_role("button", name="Save")).to_be_enabled()
        expect(page.get_by_role("status")).to_have_count(0)
        page.evaluate("""() => {
            const xhr = Object.assign(new EventTarget(), {status: 503});
            document.dispatchEvent(new CustomEvent('htmx:beforeRequest', {cancelable: true, detail: {
                elt: document.querySelector('form button'), xhr, requestConfig: {verb: 'post'}
            }}));
            xhr.dispatchEvent(new Event('loadend'));
        }""")
        expect(page.get_by_role("alert")).to_have_text("Check your connection and try again.")
        expect(page.get_by_role("button", name="Save")).to_be_enabled()
        browser.close()
    print("System scheme, print palette, and native form loading verified.")


if __name__ == "__main__":
    main()
