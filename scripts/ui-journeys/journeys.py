"""Drive the same role scenarios with physical browser input on each surface."""
import re
from time import monotonic
from urllib.parse import urlsplit

from playwright.sync_api import Error, expect


class Blocked(Exception):
    pass


class Driver:
    def __init__(self, page, keyboard, inspect, selectors=None):
        self.page = page
        self.selectors = selectors or {}
        self.keyboard = keyboard
        self.inspect = inspect
        self.clicks = self.tabs = 0
        self.audit_seconds = 0
        self.visits = []
        self.step = ""
        self.approve = None

    def select(self, selector):
        return self.page.locator(self.selectors.get(selector, selector))

    def locate(self, selector):
        return self.select(selector).filter(visible=True).first

    def checkpoint(self, name, ready="main", timeout=10_000):
        self.step = name
        target = self.locate(ready)
        expect(target).to_be_visible(timeout=timeout)
        started = monotonic()
        self.visits.append({"page": name, "path": urlsplit(self.page.url).path})
        self.inspect(name)
        self.audit_seconds += monotonic() - started

    def focus(self, target):
        expect(target).to_be_visible()
        first = None
        for _ in range(1000):
            if target.evaluate("(el) => document.activeElement === el"):
                return
            self.page.keyboard.press("Tab")
            self.tabs += 1
            current = self.page.evaluate("""() => {
                const el = document.activeElement;
                return [el.tagName, el.id, el.getAttribute('href'), el.name,
                    [...document.querySelectorAll(el.tagName)].indexOf(el)].join('|');
            }""")
            if first == current:
                break
            if first is None:
                first = current
        raise Blocked(f"Không thể Tab tới {target}")

    def activate(self, target, key="Enter"):
        if not target.count():
            raise Blocked(f"Không tìm thấy điều khiển {target}")
        if not target.is_enabled():
            raise Blocked(f"Điều khiển bị vô hiệu hóa {target}")
        if self.keyboard:
            self.focus(target)
            self.page.keyboard.press(key)
        else:
            target.click()
            self.clicks += 1

    def click(self, selector, key="Enter"):
        self.activate(self.locate(selector), key)

    def radio(self, name, value):
        group = self.page.locator(f'input[type=radio][name="{name}"]').filter(visible=True)
        target = group.and_(self.page.locator(f'[value="{value}"]')).first
        if target.is_checked():
            return
        if not self.keyboard:
            self.activate(target)
            return
        checked = group.and_(self.page.locator(":checked"))
        self.focus(checked.first if checked.count() else group.first)
        for _ in range(group.count()):
            self.page.keyboard.press("ArrowRight")
            if target.is_checked():
                return
        raise Blocked(f"Không chọn được {name}={value} bằng phím mũi tên")

    def input(self, selector, value):
        target = self.locate(selector)
        if self.keyboard:
            self.focus(target)
            if target.input_value():
                self.page.keyboard.press("Control+a")
            self.page.keyboard.type(value)
        else:
            count = 3 if target.input_value() else 1
            target.click(click_count=count)
            self.clicks += count
            # Text entry without key events stands in for pointer-led text entry.
            self.page.keyboard.insert_text(value)

    def file(self, selector, path):
        with self.page.expect_file_chooser() as event:
            self.click(selector)
        event.value.set_files(path)

    def navigate(self, path):
        # Menu disclosures are real input actions in both modes.
        link = self.locate(f'nav a[href="{path}"], header a[href="{path}"]')
        if not link.count():
            hidden = self.page.locator(f'nav details:has(a[href="{path}"]), header details:has(a[href="{path}"])')
            if hidden.count():
                self.activate(hidden.first.locator("summary").first)
            tab_group = self.page.locator(f'nav .app-nav__link:has(+ .app-nav__tabs a[href="{path}"])')
            if not link.count() and tab_group.count():
                if not tab_group.first.is_visible() and self.locate('label[for="app-menu"]').count():
                    self.click("#app-menu" if self.keyboard else 'label[for="app-menu"]', "Space")
                self.activate(tab_group.first)
                self.checkpoint("menu-group")
        self.activate(link)


class Console:
    queue = "/console/workspace/queue"
    board = "/console/workspace/dashboard"
    review = "/console/workspace/review"
    import_page = "/console/workspace/import"
    notifications = "/console/workspace/notifications"
    family_prefix = "/console/workspace/families/"

    def __init__(self, routes=None):
        for name, path in (routes or {}).items():
            setattr(self, name, path)

    bulk_action = 'a[href*="/queue/bulk"]'

    @staticmethod
    def work(driver):
        # The Console orders groups by the server-computed priority score.
        return driver.locate("#queue-list article")

    def bulk(self, driver):
        driver.activate(self.work(driver).locator(self.bulk_action).first)
        driver.checkpoint("bulk-form", "#bulk-form")
        driver.radio("operation", "REPLACE")
        driver.input("#bulk-replacement", "Plain")
        driver.click("#bulk-preview")
        driver.checkpoint("bulk-preview", "#bulk-apply-open", timeout=60_000)
        driver.click("#bulk-apply-open")
        driver.click("#bulk-apply-confirm")
        driver.checkpoint("bulk-run", "#bulk-run-rows", timeout=60_000)

    def seller(self, driver, workbook):
        driver.navigate(self.import_page)
        driver.checkpoint("import", '#file')
        driver.file("#file", workbook)
        driver.click('form:has(#file) button[type=submit]')
        driver.checkpoint("import-sheet", "#sheet-next")
        driver.click("#sheet-next")
        driver.checkpoint("mapping", "#mapping-next")
        driver.click("#mapping-next")
        driver.checkpoint("import-preview", "#commit-button")
        driver.click("#commit-button")
        expect(driver.locate("#commit-button")).to_be_hidden()
        driver.checkpoint("import-result")
        if urlsplit(driver.page.url).path != self.queue:
            driver.navigate(self.queue)
        driver.checkpoint("queue", "#queue-list")
        self.bulk(driver)
        units = driver.select('#bulk-run-rows a[href*="/families/"]')
        family = units.filter(has_text="PERF-BIG-P").first
        driver.activate(family if family.count() else units.first)
        driver.checkpoint("edit-work")
        driver.click("#review-send, #family-send")
        expect(driver.locate("#review-withdraw")).to_be_visible()
        driver.checkpoint("submitted")
        if driver.approve:
            driver.approve(urlsplit(driver.page.url).path)
            # Review notifications provide the return to the exact set.
            driver.navigate(self.notifications)
            driver.checkpoint("approval-notification", "#notice-list")
            driver.click('#notice-list a[href*="/families/"]')
            driver.checkpoint("approved-family")
        driver.click("#family-export-open, [data-export-open]")
        driver.checkpoint("export", "#fexport-form")
        driver.radio("medium", "TXT")
        expect(driver.locate("#fexport-go")).to_be_enabled()
        driver.click("#fexport-go")
        driver.checkpoint("export-done", "#fexport-download")
        with driver.page.expect_download() as download:
            driver.click("#fexport-download")
        if download.value.failure() or download.value.path().stat().st_size == 0:
            raise Blocked("Tải file xuất thất bại hoặc file rỗng.")

    def reviewer(self, driver, workbook):
        if urlsplit(driver.page.url).path != self.review:
            driver.navigate(self.review)
        driver.checkpoint("review", "#review-bulk-form")
        driver.click('main a[href*="/workspace/review/"]')
        driver.checkpoint("review-set", "#review-grid")
        driver.click('#review-grid a[data-note-column="item_name"]')
        driver.input("#review-cell-text", "Ghi rõ dung tích trong tiêu đề.")
        driver.click("#review-cell-send")
        expect(driver.locate("#review-comments .lg-threads__item")).to_be_visible()
        driver.click("#review-approve-open")
        driver.click("#review-approve-confirm")
        expect(driver.locate("#notice")).to_be_visible()
        driver.checkpoint("approved")

    def lead(self, driver, workbook):
        if urlsplit(driver.page.url).path != self.board:
            driver.navigate(self.board)
        driver.checkpoint("project-status", "#board")
        driver.navigate(self.queue)
        driver.checkpoint("queue", "#queue-list")
        self.bulk(driver)
        driver.click("#bulk-undo-open")
        driver.click("#bulk-undo-confirm")
        driver.checkpoint("bulk-undone", "#bulk-run-undone", timeout=60_000)

    def owner(self, driver, workbook):
        if urlsplit(driver.page.url).path != self.board:
            driver.navigate(self.board)
        driver.checkpoint("risk-overview", "#board")
        expect(driver.select(".lg-board__card")).to_have_count(4)
        alert = driver.locate('main a[href*="/alerts/"], main [data-alert-id] a')
        if not alert.count():
            driver.click('main a[href*="tier=TRADEMARK_HIGH"]')
            driver.checkpoint("risk-queue", "#queue-list")
            driver.click('[data-dialog-open="evidence-drawer"]')
            driver.checkpoint("risk-evidence", "dialog[open] #evidence-body")
            raise Blocked("Đã mở bằng chứng trong hàng đợi. Console chưa có màn chi tiết cảnh báo.")
        driver.activate(alert)
        driver.checkpoint("alert")


class App(Console):
    """FE-0 uses the same actions; React screens expose their own route and DOM contract."""
    queue = "/app/work"
    board = "/app/projects"
    review = "/app/review"
    import_page = "/app/import"
    notifications = "/app/notifications"
    family_prefix = "/app/families/"
    bulk_action = '[data-journey="bulk-open"], a[href*="/app/work/bulk"]'
    listings = 'section[aria-label="Listing"]'

    def seller(self, driver, workbook):
        """UX-1: the seller lands on the list of listings and works from it, with no menu to go through: import, the first set that needs a fix, send."""
        driver.checkpoint("listings", f"{self.listings} table, {self.listings} h2")
        driver.click(f'main a[href$="/workspace/import"]')
        driver.checkpoint("import", '#file')
        driver.file("#file", workbook)
        driver.click('form:has(#file) button[type=submit]')
        driver.checkpoint("import-sheet", "#sheet-next")
        driver.click("#sheet-next")
        driver.checkpoint("mapping", "#mapping-next")
        driver.click("#mapping-next")
        driver.checkpoint("import-preview", "#commit-button")
        driver.click("#commit-button")
        expect(driver.locate("#commit-button")).to_be_hidden()
        driver.checkpoint("import-result")
        driver.navigate("/app/listings")
        driver.checkpoint("listings-after-import", f"{self.listings} table")
        rows = driver.select(f"{self.listings} tbody tr")
        # the set the import made, or else the first one that needs a fix: the list is ordered so the first row is the next thing to do
        target = rows.filter(has_text="PERF-BIG-P").first
        driver.activate((target if target.count() else rows.first).locator("button"))
        driver.checkpoint("edit-work")
        driver.click("#review-send, #family-send")
        expect(driver.locate("#review-withdraw")).to_be_visible()
        driver.checkpoint("submitted")
        if driver.approve:
            driver.approve(urlsplit(driver.page.url).path)
            driver.navigate(self.notifications)
            driver.checkpoint("approval-notification", "#notice-list")
            driver.click('#notice-list a[href*="/families/"]')
            driver.checkpoint("approved-family")
        driver.click("#family-export-open, [data-export-open]")
        driver.checkpoint("export", "#fexport-form")
        driver.radio("medium", "TXT")
        expect(driver.locate("#fexport-go")).to_be_enabled()
        driver.click("#fexport-go")
        driver.checkpoint("export-done", "#fexport-download")
        with driver.page.expect_download() as download:
            driver.click("#fexport-download")
        if download.value.failure() or download.value.path().stat().st_size == 0:
            raise Blocked("Tải file xuất thất bại hoặc file rỗng.")


ROLES = ("seller", "reviewer", "lead", "owner")


def run(page, surface, role, mode, workbook, inspect, approve=None, contract=None):
    contract = contract or {}
    driver = Driver(page, mode == "keyboard", inspect, contract.get("selectors"))
    driver.approve = approve
    errors, http_errors, navigations = [], [], []
    page.on("framenavigated", lambda frame: navigations.append(urlsplit(frame.url).path)
            if frame == page.main_frame else None)
    page.on("console", lambda message: errors.append(message.text) if message.type == "error" else None)
    page.on("pageerror", lambda error: errors.append(str(error)))
    page.on("response", lambda response: http_errors.append({
        "status": response.status, "method": response.request.method, "path": urlsplit(response.url).path
    }) if response.status >= 400 else None)
    started = monotonic()
    status, reason = "hoàn tất", ""
    entry_status = None
    try:
        response = page.goto(f"/{surface}?lang=vi", wait_until="load")
        entry_status = response.status if response else None
        if not response or response.status >= 400 or not urlsplit(page.url).path.startswith(f"/{surface}"):
            if page.locator("body").count():
                driver.checkpoint("entry-error", "body")
            missing = surface == "app" and not contract and response and response.status in (401, 404)
            status = "chưa có" if missing else "bị chặn"
            reason = f"HTTP {response.status if response else '?'} · {urlsplit(page.url).path}"
        elif surface == "app" and contract.get("shellOnly"):
            driver.checkpoint("shell", "main .state a")
            project = page.get_by_role("combobox", name="Project", exact=True)
            expect(project).to_be_visible()
            if project.locator("option").count() > 1:
                if driver.keyboard:
                    driver.focus(project)
                    project.press("ArrowDown")
                    project.press("Enter")
                else:
                    project.click()
                    driver.clicks += 1
                    project.select_option(index=1)
                expect(page).to_have_url(re.compile(r"[?&]project="))
                driver.checkpoint("project", "main .state a")
        else:
            driver.checkpoint("entry")
            adapter = Console() if surface == "console" else App(contract.get("routes"))
            getattr(adapter, role)(driver, workbook)
    except (Blocked, AssertionError, Error) as error:
        status, reason = "bị chặn", str(error).split("Call log:", 1)[0].strip()
        reason = f"{driver.step or 'entry'} · {reason}"
        driver.checkpoint("blocked", "body")
    return {
        "role": role, "surface": surface, "input": mode, "status": status, "reason": reason,
        "entryHttp": entry_status,
        "clicks": driver.clicks, "tabs": driver.tabs, "visits": driver.visits,
        "navigations": navigations,
        "seconds": max(0, monotonic() - started - driver.audit_seconds),
        "consoleErrors": errors, "httpErrors": http_errors,
    }
