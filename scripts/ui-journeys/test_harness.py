"""Regression checks for input-mode separation and baseline heuristics."""
import os
import unittest

from playwright.sync_api import sync_playwright

from baseline import prioritize
from journeys import Driver, run
from quality import HEURISTICS, PRIMARY, comparisons


class BrowserTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.playwright = sync_playwright().start()
        cls.addClassCleanup(cls.playwright.stop)
        cls.browser = cls.playwright.chromium.launch(executable_path=os.environ.get("LG_CHROMIUM_PATH"))
        cls.addClassCleanup(cls.browser.close)

    def setUp(self):
        self.page = self.browser.new_page()
        self.addCleanup(self.page.close)

    def test_radio_group_and_activation_use_no_pointer(self):
        self.page.set_content("""
            <main><input type="radio" name="op" value="default" checked>
            <input type="radio" name="op" value="replace"><input id="text">
            <button id="save">Save</button></main>
            <script>window.events = [];
            document.addEventListener('pointerdown', () => events.push('pointer'));
            document.querySelector('button').addEventListener('click', () => events.push('save'));</script>
        """)
        driver = Driver(self.page, True, lambda _: None)
        driver.radio("op", "replace")
        driver.input("#text", "Mẫu")
        driver.click("#save")
        self.assertEqual(self.page.input_value("#text"), "Mẫu")
        self.assertEqual(self.page.evaluate("window.events"), ["save"])
        self.assertEqual((driver.clicks, driver.tabs), (0, 3))

    def test_mouse_text_has_no_keyboard_events(self):
        self.page.set_content("""
            <input id="text" value="Some words">
            <script>window.keys = 0;
            document.addEventListener('keydown', () => keys++);</script>
        """)
        driver = Driver(self.page, False, lambda _: None)
        driver.input("#text", "Mẫu")
        self.assertEqual(self.page.input_value("#text"), "Mẫu")
        self.assertEqual(self.page.evaluate("window.keys"), 0)
        self.assertEqual((driver.clicks, driver.tabs), (3, 0))

    def test_app_routes_use_the_same_keyboard_driver(self):
        with self.browser.new_context(base_url="http://127.0.0.1:8123") as context:
            page = context.new_page()
            pages = {
                "/app": '<nav><a href="/app/risk">Risques</a></nav><main>Accueil</main>',
                "/app/risk": '<main id="overview">' + '<article></article>' * 4 +
                             '<a href="/app/alerts/one">Ouvrir</a></main>',
                "/app/alerts/one": '<main>Un signalement</main>',
            }
            page.route("**/*", lambda route: route.fulfill(
                content_type="text/html", body=pages[route.request.url.split(":8123")[1].split("?")[0]]))
            checkpoints = []
            results = run(page, "app", "owner", "keyboard", None, checkpoints.append,
                          contract={"routes": {"board": "/app/risk"},
                                    "selectors": {"#board": "#overview", ".lg-board__card": "article"}})
            self.assertEqual(results["status"], "hoàn tất")
            self.assertEqual(checkpoints, ["entry", "risk-overview", "alert"])
            self.assertEqual((results["clicks"], results["tabs"]), (0, 2))

    def test_newcomer_checks_ignore_hidden_text_and_described_controls(self):
        self.page.set_content("""
            <html lang="vi"><main>
            <button disabled id="blocked">Xuất</button>
            <button disabled aria-describedby="why">Duyệt</button><p id="why">Chờ xử lý</p>
            <section class="lg-empty">Chưa có dữ liệu</section>
            <p class="lg-banner--error" role="alert">Có lỗi</p>
            <span class="lg-chip--status" style="display:inline-block;width:8px;height:8px"></span>
            <p>Mức HIGH · ??workspace.missing_vi?? · vai trò owner</p><p hidden>ERROR</p>
            <p>perf-owner-3@example.test</p>
            </main></html>
        """)
        issues = self.page.evaluate(HEURISTICS, {"primary": PRIMARY, "messages": {"sample.error": "Có lỗi"}})
        self.assertEqual({issue["code"] for issue in issues}, {
            "h1", "no-primary", "disabled-no-reason", "empty-no-action", "error-no-recovery", "color-only", "vi-copy"
        })
        self.assertEqual([i["target"] for i in issues if i["code"] == "disabled-no-reason"], ["#blocked"])
        self.assertEqual([i["detail"] for i in issues if i["code"] == "error-no-recovery"], ["sample.error"])
        self.assertEqual([i["detail"] for i in issues if i["code"] == "vi-copy"],
                         ["HIGH", "??workspace.missing_vi??", "owner"])


class ComparisonTest(unittest.TestCase):
    def test_issue_ranking_merges_one_blocker_and_ignores_an_unshipped_app(self):
        blocker = {"surface": "console", "role": "owner", "page": "blocked", "code": "journey-blocked",
                   "level": "chặn", "detail": "mouse: Thiếu màn cảnh báo", "target": None, "occurrences": 1}
        app_error = dict(blocker, surface="app", page="entry-error", code="axe:document-title")
        rows = [{"surface": "app", "role": "owner", "input": "keyboard", "tabs": 0, "status": "chưa có"}]
        issues = prioritize([blocker, dict(blocker, detail="keyboard: Thiếu màn cảnh báo"), app_error], rows)
        self.assertEqual([(issue["detail"], issue["occurrences"]) for issue in issues],
                         [("Thiếu màn cảnh báo", 2)])

    def test_reports_deltas_even_when_status_changes(self):
        row = {"surface": "console", "role": "seller", "input": "keyboard", "status": "bị chặn",
               "clicks": 0, "tabs": 22}
        before = {"journeys": [row], "issues": [{}, {}]}
        after = {"journeys": [dict(row, tabs=16, status="hoàn tất")], "issues": [{}]}
        self.assertEqual(list(comparisons(before, after)), [
            "console/seller/keyboard: click +0, Tab -6 (bị chặn → hoàn tất)", "Vấn đề: -1"
        ])


if __name__ == "__main__":
    unittest.main()
