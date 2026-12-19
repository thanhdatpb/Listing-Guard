"""The sign-in journeys of the quality bench (UX-7): a person without a session gets in by an e-mail link.

The link is read from the development log, as the other journeys do. The time spent waiting for the log is left out of the
seconds, and so is the time of the pictures and of axe. The same steps are asked of every revision: where a page offers no way
on, the journey records it and goes on as a person would, by typing an address.
"""
import re
import time
from time import monotonic
from urllib.parse import urlsplit

from playwright.sync_api import Error

from journeys import Blocked, Driver
from quality import PERF_READ

LINK = re.compile(r"Development sign-in link\D*?(https?://\S+)")
# not the page any role starts on, so that coming back to it shows
WANTED = "/console/workspace/export"
EMAIL = "input[name=email]"
SEND = "main form:has(input[name=email]) button[type=submit]"
CONFIRM = "main form[action$='/login/verify'] button[type=submit]"
CHOOSER = "/console/start"
# every link sets this password; synthetic accounts of a throwaway database only
PASSWORD = "synthetic-password-1"
FORGOT = "main a[href$='/login/forgot']"


def set_password(page):
    page.fill("input[name=password]", PASSWORD)
    page.fill("input[name=confirm]", PASSWORD)
# the order matters on one database: "first" is the only one that leaves a chosen project behind
ORDER = ("return", "used-link", "nojs", "first")


class Journey:
    def __init__(self, page, keyboard, log, inspect):
        self.page = page
        self.log = log
        self.waited = 0
        self.seen = 0
        self.restart = None
        self.driver = Driver(page, keyboard, inspect)
        self.notes = {}

    def request(self, email):
        """Types the address, unless the page already holds it, and asks for a password link."""
        if self.page.locator("input[name=password]").count():
            with self.page.expect_navigation(wait_until="load"):
                self.driver.click(FORGOT)
        field = self.driver.locate(EMAIL)
        if not field.count():
            raise Blocked("Không có ô email.")
        focused = field.evaluate("el => document.activeElement === el")
        self.seen = len(self.log.read_text(encoding="utf-8", errors="replace"))
        if field.input_value() != email:
            if focused:
                self.page.keyboard.press("Control+a")
                if self.driver.keyboard:
                    self.page.keyboard.type(email)
                else:
                    self.page.keyboard.insert_text(email)
            else:
                self.driver.input(EMAIL, email)
        with self.page.expect_navigation(wait_until="load"):
            if self.driver.keyboard and field.evaluate("el => document.activeElement === el"):
                self.page.keyboard.press("Enter")
            else:
                self.driver.click(SEND)

    def link(self):
        started = monotonic()
        try:
            for _ in range(60):
                found = LINK.findall(self.log.read_text(encoding="utf-8", errors="replace")[self.seen:])
                if found:
                    parts = urlsplit(found[-1])
                    return parts.path + "?" + parts.query
                time.sleep(0.25)
            raise Blocked("Không thấy link trong log (tối đa 5 link mỗi email trong 15 phút).")
        finally:
            self.waited += monotonic() - started

    def confirm(self):
        set_password(self.page)
        with self.page.expect_navigation(wait_until="load"):
            self.driver.click(CONFIRM)

    def path(self):
        return urlsplit(self.page.url).path

    # ------------------------------------------------------------ the scenarios

    def returns(self, email, other):
        self.page.goto(WANTED + "?lang=vi", wait_until="load")
        self.notes["loginJsBytes"] = self.page.evaluate(PERF_READ)["jsBytes"]
        self.driver.checkpoint("login")
        self.request(email)
        self.driver.checkpoint("sent")
        self.page.goto(self.link(), wait_until="load")
        self.driver.checkpoint("verify")
        self.confirm()
        self.notes["landed"] = self.path()
        if self.path() != WANTED:
            self.driver.navigate(WANTED)
        self.driver.checkpoint("arrived")
        if self.path() != WANTED:
            raise Blocked(f"Không về được {WANTED}, đang ở {self.path()}.")

    def used_link(self, email, other):
        self.page.goto("/login?lang=vi", wait_until="load")
        self.request(email)
        link = self.link()
        with other() as context:
            elsewhere = context.new_page()
            elsewhere.goto(link, wait_until="load")
            set_password(elsewhere)
            with elsewhere.expect_navigation(wait_until="load"):
                elsewhere.locator(CONFIRM).click()
        self.page.goto(link, wait_until="load")
        # from here on: what it costs to get a new link
        self.driver.clicks = self.driver.tabs = 0
        self.driver.audit_seconds = self.waited = 0
        self.restart = monotonic()
        self.driver.checkpoint("link-used")
        if not self.driver.locate(EMAIL).count():
            # the language links also start with /login: they are not a way on
            onward = self.driver.locate('main a[href^="/login"]:not([hreflang])')
            if onward.count():
                with self.page.expect_navigation(wait_until="load"):
                    self.driver.activate(onward)
            else:
                self.notes["deadEnd"] = True
                self.page.goto("/login?lang=vi", wait_until="load")
        self.notes["prefilled"] = self.driver.locate(EMAIL).input_value() == email
        self.request(email)
        self.driver.checkpoint("resent")

    def first(self, email, other):
        self.page.goto("/login?lang=vi", wait_until="load")
        self.request(email)
        self.page.goto(self.link(), wait_until="load")
        self.confirm()
        self.notes["landed"] = self.path()
        if self.path() == CHOOSER:
            self.driver.checkpoint("choose-project")
            with self.page.expect_navigation(wait_until="load"):
                self.driver.click("main form button[type=submit]")
        self.driver.checkpoint("landed")
        if self.path() == "/login":
            raise Blocked("Vẫn ở trang đăng nhập.")


def run(browser, options, scenario, mode, log, email, audit):
    """One scenario in a new browser profile; the returned row has the shape of the other journeys."""
    errors, http_errors, navigations = [], [], []
    plain = scenario == "nojs"
    with browser.new_context(**options, viewport=audit.viewport(1440), java_script_enabled=not plain) as context:
        page = context.new_page()
        page.set_default_timeout(audit.args.timeout * 1000)
        page.on("framenavigated", lambda frame: navigations.append(urlsplit(frame.url).path)
                if frame == page.main_frame else None)
        page.on("console", lambda message: errors.append(message.text) if message.type == "error" else None)
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.on("response", lambda response: http_errors.append({
            "status": response.status, "method": response.request.method, "path": urlsplit(response.url).path
        }) if response.status >= 400 else None)

        def inspect(name):
            if not plain:
                audit.audit(page, "signin", scenario, mode, name)

        journey = Journey(page, mode == "keyboard", log, inspect)
        started = monotonic()
        status, reason = "hoàn tất", ""
        step = {"return": journey.returns, "used-link": journey.used_link, "first": journey.first,
                "nojs": journey.returns}[scenario]
        try:
            step(email, lambda: browser.new_context(**options))
        except (Blocked, AssertionError, Error) as error:
            status = "bị chặn"
            reason = f"{journey.driver.step or 'login'} · {str(error).split('Call log:', 1)[0].strip()}"
            inspect("blocked")
        seconds = monotonic() - (journey.restart or started) - journey.driver.audit_seconds - journey.waited
        if journey.notes.get("deadEnd") and not plain:
            entry = next(e for e in reversed(audit.pages) if e["page"] == "link-used" and e["input"] == mode)
            audit.add(entry, entry["variants"][0], "dead-end", "làm chậm", "Trang link đã dùng không có lối đi tiếp")
        return {
            "role": scenario, "surface": "signin", "input": mode, "status": status, "reason": reason, "entryHttp": None,
            "clicks": journey.driver.clicks, "tabs": journey.driver.tabs, "visits": journey.driver.visits,
            "navigations": navigations, "seconds": max(0, seconds),
            "consoleErrors": errors, "httpErrors": http_errors, **journey.notes,
        }
