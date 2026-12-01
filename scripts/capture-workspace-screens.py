"""Exercise the live Workspace browser test server over its synthetic data and optionally save the fictional screenshots.

Started by WorkspaceBrowserIntegrationTest, which seeds the dataset (WorkspaceDemoDataset) and writes a manifest of ids and file paths; the arguments are:

    python3 scripts/capture-workspace-screens.py <manifest.json>

With "components": true in the manifest (ConsoleStyleGuideBrowserIntegrationTest, ADR-065) it takes only the style guide /console/_components of the component library, in English and
Vietnamese and in both themes (components-<language>-<theme>.png), and drives its parts: the filter bar that keeps its state in the address, the selection of rows with its
bar, the dialog and the drawer (focus in, Escape out, focus back), the keyboard shortcuts and the toast.

With "projects": true in the manifest (ProjectsBrowserIntegrationTest, ADR-066) it takes the project picker, the Projects page, one project with its settings, the people of a project, its
brands and the accounts page, for an OWNER and for a SELLER, in both themes, in English and (a check) in Vietnamese, and drives the picker, a setting and the pages a seller may not open:
project-<name>-<role>-<theme>.png.

With "ruleProfile": true in the manifest (RuleProfilesBrowserIntegrationTest, ADR-067) it takes the page "Hồ sơ rule" of a project for an OWNER (the table, a level changed with its reason, the allowlist and the
history, and a listing with the source and the level of its findings): rule-profile-<name>-<theme>.png, drives the change and the allowlist (and puts both back), and checks that a SELLER cannot open the page.
With "ruleProfileBefore": true (RuleProfilesBeforeBrowserIntegrationTest) it takes the same listing page with the profiles OFF, the "before" picture: rule-profile-listing-before.

With "projectsBefore": true (ProjectsBeforeBrowserIntegrationTest) it takes the list and the accounts page with the projects OFF, the "before" pictures of the same two pages that the "projects" run takes
with the projects on: workspace-before and workspace-accounts-before.

With "listingPage": true in the manifest (ListingPageBrowserIntegrationTest, ADR-068) a SELLER works on one listing on the unified page: the brand and the findings, a title typed with an invented watchlist mark, the test of the unsaved text
(it says "not saved", has no feedback buttons and writes nothing), the finding that scrolls to its words and selects them, Ctrl+S that keeps the scroll and the field, "false positive" on a finding of the saved text, the next
and the previous listing, the Vietnamese words and a narrow window: workspace-listing-<theme>. With "listingPageBefore": true (ListingPageBeforeBrowserIntegrationTest) it takes the detail page and the editor of the same
listing with the page OFF: workspace-listing-before-detail and workspace-listing-before-edit.

With "queue": true in the manifest (QueueBrowserIntegrationTest, ADR-073) it drives the whole demo of the work queue in Vietnamese: an OWNER counts what a new mark of the project's watchlist would
flag and saves it, sees the audit at work (the test starts it only when the script writes the marker file the manifest names), finds the group of the new mark, reads what changing it would touch
and the evidence in its drawer, fixes it in bulk in three steps, undoes the run, fixes it again, has the sets reviewed and downloads what changed; a SELLER lands on the queue. Pictures of the
queue (with work, empty, auditing), the preview, the run and the evidence drawer in both themes, and at 390 px: workspace-queue-<name>-<theme>.png.

With "variations": true in the manifest (VariationsBrowserIntegrationTest, ADR-070) an OWNER writes the SKU patterns of a project (chips, the problem under the field, the next SKUs, the drawer of the tokens)
and a SELLER works on a family that was posted: the line "3 children not exported yet", the screen of changes with the difference against the exported version and the case where that version is
gone, the export dialog by scope, the three steps of adding children, the export of what changed with its toast and its file, and the empty screen of a project with nothing to export, in both
themes, in Vietnamese and at 390 px: workspace-variations-<name>-<theme>. With "variationsBefore": true (VariationsBeforeBrowserIntegrationTest) it takes the page of the posted family with the variations
OFF: workspace-variations-before-family. When LG_AXE_PATH names a copy of axe-core (not in the repository: install it in the session), every page of the run is also checked with it and a serious or
critical violation fails the run.

With "templateRequirements": true in the manifest (TemplateRequirementsBrowserIntegrationTest, ADR-071) an OWNER reads the tab "Yêu cầu của template" of a template read in full, in part, with no definition sheet, with no
file, never read and with a file that cannot be read, filters its columns, marks one by hand in the drawer (Esc closes it and gives the focus back) and finds the notice that counts the listings audited again; a SELLER
reads the tab with no button of a change, and works on a family whose template requires three columns (the mark on the header with its source, the cell of an empty required column marked as an error, the group "Template"
of the summary, the filter "only the rows that miss a required column", the list of valid values as a choice that still takes a pasted value and says at once that it is not in the list) and on a listing of its own, in both themes,
in Vietnamese and at 390 px: tplreq-<name>-<theme>.

With "menu": true in the manifest (ConsoleMenuBrowserBase, ADR-064) it takes only the menu of the Console in its mode ("mode": "classic" or "workspace") for an ADMIN and a
MEMBER, in both themes, and checks which entries and which paths the mode shows: console-menu-<mode>-<role>-<theme>.png (English; the Vietnamese menu is held by
ConsoleWorkspaceModeTest).

With "logo": true in the manifest (ConsoleLogoBrowserIntegrationTest, UX-16 of PREVIEW-2) it counts the lockup images a person sees (offsetParent not null) on the sign-in page, on the
page of a sign-in link and in the sidebar of the home page, with a light and with a dark system and for each choice of the theme picker (System, Light, Dark): exactly one, loaded, in
the file of the theme in force; on paper the two sign-in pages show the cobalt file. It takes no picture.

Environment: LG_WORKSPACE_URL and LG_WORKSPACE_TEST_ASSERTION (set by the test, a local server only; LG_WORKSPACE_MEMBER_ASSERTION is the MEMBER's for the menu run),
LG_WORKSPACE_SCREENSHOTS (a folder: keep the PNG files),
LG_CHROMIUM_PATH (an installed Chromium, when Playwright's own was not downloaded). Nothing here saves anything in the workspace: a re-import stops at its
preview, a clone at its preview, a status change before the button. Screenshots are 1280 px wide, English, once in the light and once in the dark theme.
"""

import json
import os
import re
import sys
import time
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright


WORKSPACE = "/console/workspace"
VIEWPORT = {"width": 1280, "height": 820}
MAX_IMAGE_HEIGHT = 1800


def checked_page(page, main):
    expect(page.locator(f"main#{main}")).to_be_visible()
    expect(page.locator("html")).to_have_attribute("lang", "en")
    expect(page.locator("#demo-banner")).to_contain_text("DEMO DATA")


def open_page(page, path, main):
    response = page.goto(path, wait_until="domcontentloaded")
    if response is None or not response.ok:
        raise RuntimeError(f"Workspace test page failed: {path}")
    checked_page(page, main)


def save_screen(page, folder, name, theme, max_height=MAX_IMAGE_HEIGHT, width=None):
    if folder is None:
        return
    viewport = {"width": width or VIEWPORT["width"], "height": VIEWPORT["height"]}
    page.evaluate("document.fonts.ready")
    # a table keeps the height of its rows here (the Console caps it at 32rem and scrolls it), so the picture shows the rows
    page.add_style_tag(content=".lg-table-wrap { max-block-size: none; }")
    # The side bar is as tall as the window: give the window the height of the page (at most MAX_IMAGE_HEIGHT; a longer page shows its top).
    page.set_viewport_size(viewport)
    height = page.evaluate("Math.max(document.documentElement.scrollHeight, (document.querySelector('.app-side') || document.body).scrollHeight)")
    page.set_viewport_size({"width": viewport["width"], "height": min(max(height, VIEWPORT["height"]), max_height)})
    try:
        page.evaluate("window.scrollTo(0, 0)")
        page.screenshot(path=folder / f"{name}-{theme}.png", animations="disabled", scale="css")
    finally:
        page.set_viewport_size(VIEWPORT)
    optimize_png(folder / f"{name}-{theme}.png")


def save_element(page, locator, folder, name, theme, width=None):
    """A picture of one part of a long page (the findings table of a listing); a wider window shows every column of a wide table."""
    if folder is None:
        return
    page.evaluate("document.fonts.ready")
    page.add_style_tag(content=".lg-table-wrap { max-block-size: none; }")
    if width:
        page.set_viewport_size({"width": width, "height": VIEWPORT["height"]})
    try:
        locator.scroll_into_view_if_needed()
        locator.screenshot(path=folder / f"{name}-{theme}.png", animations="disabled", scale="css")
    finally:
        page.set_viewport_size(VIEWPORT)
    optimize_png(folder / f"{name}-{theme}.png")


def optimize_png(path):
    try:
        from PIL import Image
    except ImportError:
        return
    candidate = path.with_suffix(".optimized.png")
    with Image.open(path) as image:
        image.save(candidate, optimize=True)
    if candidate.stat().st_size < path.stat().st_size:
        candidate.replace(path)
    else:
        candidate.unlink()


def set_theme(page, theme):
    page.locator("#console-theme").select_option(theme)
    expect(page.locator("html")).to_have_attribute("data-console-theme", theme)


def run_import(page, account, workbook, theme, sku_col=0):
    """The first three steps of a re-import: file, sheet, mapping. Returns on the preview; nothing is committed."""
    open_page(page, f"{WORKSPACE}/import?lang=en", "workspace-import")
    set_theme(page, theme)
    page.locator("#account").select_option(account)
    page.locator("#kind").select_option("AMAZON_BULK")
    page.locator("#file").set_input_files(workbook)
    page.locator("#import-form button[type=submit]").click()
    checked_page(page, "workspace-sheet")
    expect(page.locator("#sheet-preview")).to_contain_text("item_sku")
    page.locator("#sheet").select_option("Template")
    page.locator("#fieldRow").fill("3")
    page.locator("#firstDataRow").fill("4")
    page.locator("#skuCol").select_option(str(sku_col))
    return page


def import_screens(page, manifest, folder, theme):
    """workspace-import-sheet, workspace-mapping and workspace-preview: a re-import into the second Amazon account (other template, other columns)."""
    run_import(page, manifest["accountB"], manifest["fileB"], theme)
    save_screen(page, folder, "workspace-import-sheet", theme)
    page.locator("#sheet-next").click()
    checked_page(page, "workspace-mapping")
    expect(page.locator("html")).to_have_attribute("data-console-theme", theme)
    expect(page.locator("#mapping-table")).to_contain_text("item_name")
    expect(page.locator("#mapping-table")).to_contain_text("fabric_note")
    save_screen(page, folder, "workspace-mapping", theme)
    page.locator("#mapping-next").click()
    checked_page(page, "workspace-preview")
    expected = manifest["expectedB"]
    for name in ("created", "updated", "unchanged", "errors"):
        expect(page.locator(f"#count-{name}")).to_have_text(str(expected[name]))
    expect(page.locator("#preview-issues")).to_be_visible()
    save_screen(page, folder, "workspace-preview", theme)


def conflict_screen(page, manifest, folder, theme):
    """workspace-conflict: the file of account A is read again after two of its listings were edited in the workspace."""
    run_import(page, manifest["accountA"], manifest["fileA"], theme)
    page.locator("#sheet-next").click()
    checked_page(page, "workspace-mapping")
    page.locator("#mapping-next").click()
    checked_page(page, "workspace-preview")
    expect(page.locator("#preview-edited")).to_be_visible()
    expect(page.locator("#preview-edited-table")).to_contain_text("TOTE-N")
    expect(page.locator("#preview-edited-table")).to_contain_text("POSTER-A3")
    expect(page.locator("#count-edited")).to_have_text("2")
    save_screen(page, folder, "workspace-conflict", theme)


def list_screen(page, folder, theme):
    open_page(page, WORKSPACE, "workspace-page")
    set_theme(page, theme)
    expect(page.locator("#workspace-filters select[name=check]")).to_be_visible()
    table = page.locator("#workspace-table")
    for state in ("Clean", "Warning", "Error", "New risk", "Not fully checked"):
        expect(table).to_contain_text(state)
    for sku in ("TOTE-S", "MUG-004", "PILLOW-SET", "ETSY-TOTE-1"):
        expect(table).to_contain_text(sku)
    save_screen(page, folder, "workspace-list", theme)


def detail_screen(page, manifest, folder, theme):
    open_page(page, f"{WORKSPACE}/listings/{manifest['detail']}", "workspace-detail")
    mark = page.locator("#audit-content .lg-hl--severe mark").filter(has_text="Vellumzoq")
    mark.focus()
    expect(mark).to_be_focused()
    tooltip = page.locator("#" + mark.get_attribute("aria-describedby"))
    expect(tooltip).to_be_visible()
    expect(tooltip).to_contain_text("New risk")
    expect(page.locator("#audit-table tr[data-new=true]").first).to_be_visible()
    save_screen(page, folder, "workspace-detail", theme)


def audit_screen(page, folder, theme):
    open_page(page, f"{WORKSPACE}/audit", "workspace-audit-page")
    expect(page.locator("#audit-progress")).to_have_attribute("aria-busy", "false")
    expect(page.locator("#audit-history")).to_contain_text("Watchlist changed")
    expect(page.locator("#audit-email-form input[name=enabled]")).to_be_visible()
    save_screen(page, folder, "workspace-audit", theme)


def editor_screen(page, manifest, folder, theme):
    """workspace-editor: the counters against the ruleset's limits and, further down the same page, the text the audit marked.

    The page is about 4,000 px long (every mapped column is a group), so the picture leaves out the groups that have no counter, the
    collapsed passthrough columns and the hidden ones: what is shown is the page's own markup, only shorter, so that the counters and the marked
    text are in one frame of at most 1,800 px. Nothing is changed or saved."""
    open_page(page, f"{WORKSPACE}/listings/{manifest['editor']}/edit", "workspace-edit")
    expect(page.locator("#audit-content mark").filter(has_text="Grumbleflux").first).to_be_visible()
    title = page.locator("fieldset[data-target=title] .counter")
    expect(title).to_be_visible()
    expect(title).to_have_class("lg-field__hint counter over")
    page.add_style_tag(content=(
        "fieldset.lg-edit-group:not([data-target=sku]):not([data-target=title]):not([data-target=bullet_points])"
        ":not([data-target=search_terms]) { display: none; } #edit-passthrough { display: none; }"))
    save_screen(page, folder, "workspace-editor", theme)


def compare_screen(page, manifest, folder, theme):
    """workspace-compare: a clone whose title is still the original's, with the columns that were not edited yet."""
    open_page(page, f"{WORKSPACE}/listings/{manifest['compare']}/edit", "workspace-edit")
    expect(page.locator("#edit-compared")).to_be_visible()
    expect(page.locator("#edit-title-warning")).to_be_visible()
    expect(page.locator("#edit-title-original")).to_be_visible()
    expect(page.locator("fieldset[data-target=title] .lg-chip--flag")).to_contain_text("Not edited yet")
    save_screen(page, folder, "workspace-compare", theme)


def history_screen(page, manifest, folder, theme):
    """workspace-history: two versions of a clone and what differs between them."""
    open_page(page, f"{WORKSPACE}/listings/{manifest['history']}/history", "workspace-history")
    expect(page.locator("#history-table")).to_contain_text("Clone")
    expect(page.locator("#history-table")).to_contain_text("Edit")
    page.locator("#history-compare").click()
    checked_page(page, "workspace-history")
    expect(page.locator("#history-changes-table")).to_be_visible()
    save_screen(page, folder, "workspace-history", theme)


def pick(page, sku):
    row = page.locator("#workspace-table tbody tr").filter(has_text=sku).first
    row.locator("input[name=listing]").check()


def clone_screen(page, manifest, folder, theme):
    """workspace-clone: the new SKUs and the columns of the first account laid on the template of the second one. Nothing is created."""
    open_page(page, WORKSPACE, "workspace-page")
    pick(page, manifest["cloneSku"])
    page.locator("#bulk-clone").click()
    checked_page(page, "workspace-clone")
    page.locator("#clone-target").select_option(label=manifest["cloneTarget"])
    page.locator("input[name=family]").check()
    page.locator("#clone-find").fill("TOTE")
    page.locator("#clone-replace").fill("BAG")
    page.locator("#clone-refresh").click()
    expect(page.locator("#clone-items")).to_contain_text("BAG-P")
    expect(page.locator("#clone-items tbody tr")).to_have_count(4)
    expect(page.locator("#clone-pairs")).to_be_visible()
    expect(page.locator("#clone-unmapped")).to_be_visible()
    save_screen(page, folder, "workspace-clone", theme)


def status_screen(page, manifest, folder, theme):
    """workspace-status: drafts held back by the gate, and the administrator's reason box. The button is not pressed."""
    open_page(page, WORKSPACE, "workspace-page")
    for sku in manifest["statusSkus"]:
        pick(page, sku)
    page.locator("#bulk-ready").click()
    checked_page(page, "workspace-status")
    expect(page.locator("#status-table")).to_contain_text("MUG-004")
    expect(page.locator("#status-open")).to_be_visible()
    page.locator("#status-open input[name=open]").check()
    page.locator("#status-reason").fill("The mark of this fictional listing belongs to the seller")
    save_screen(page, folder, "workspace-status", theme)


def export_screen(page, manifest, folder, theme):
    """workspace-export: the confirmation of an export of selected listings, with the ones that cannot go listed with their reason. Nothing is exported."""
    open_page(page, WORKSPACE, "workspace-page")
    for sku in ("MUG-004", "MUG-001-B", "TOTE-S"):
        pick(page, sku)
    page.locator("#bulk-export").click()
    checked_page(page, "workspace-export")
    expect(page.locator("#export-summary")).to_be_visible()
    expect(page.locator("#export-held-table")).to_contain_text("MUG-004")
    save_screen(page, folder, "workspace-export", theme)


def etsy_copy_screen(page, manifest, folder, theme):
    """workspace-etsy-copy: the panel "copy each item" of an Etsy listing. Nothing is copied or posted."""
    open_page(page, WORKSPACE, "workspace-page")
    page.locator("#workspace-table tbody tr").filter(has_text="ETSY-TOTE-1").first.locator("a").first.click()
    checked_page(page, "workspace-detail")
    expect(page.locator("#etsy-copy-table")).to_be_visible()
    page.locator("#etsy-copy").scroll_into_view_if_needed()
    save_screen(page, folder, "workspace-etsy-copy", theme)


SHEET_PATHS = ("/console/bulk", "/console/check/edit", "/console/reaudit", "/console/history")


def signing(origin, assertion):
    """A route handler that sends the sign-in assertion of one person to the local server only (a closure: Playwright reads the handler's arguments)."""
    def handler(route):
        if route.request.url.startswith(origin + "/"):
            route.continue_(headers={**route.request.headers, "Cf-Access-Jwt-Assertion": assertion})
        else:
            route.abort()
    return handler


def project_screens(page, manifest, role, folder, theme):
    """The pages of the projects (ADR-066) for one person in one theme. An OWNER drives the picker, the projects, a setting, the people and the brands; a SELLER
    sees one project, no picker to choose from and no page of the projects. Nothing here saves anything but the one setting the OWNER's run changes back."""
    def open_project_page(path, main, language="en"):
        response = page.goto(path, wait_until="domcontentloaded")
        if response is None or not response.ok:
            raise RuntimeError(f"Project page failed: {path} ({None if response is None else response.status})")
        expect(page.locator(f"main#{main}")).to_be_visible()
        expect(page.locator("html")).to_have_attribute("lang", language)
        set_theme(page, theme)

    alpha, beta = manifest["alpha"], manifest["beta"]
    # the choice of the picker is kept for the person and shared by the pages, so a run starts from "all projects" for an owner
    open_project_page(f"{WORKSPACE}?lang=en" + ("&project=all" if role == "owner" else ""), "workspace-page")
    expect(page.locator("#project-scope")).to_be_visible()
    if role == "owner":
        picker = page.locator("#project-scope select")
        expect(picker).to_be_visible()
        expect(page.locator("#workspace-table")).to_contain_text("ALPHA-1")
        expect(page.locator("#workspace-table")).to_contain_text("BETA-1")
        save_screen(page, folder, "project-picker-all", theme)
        picker.select_option(beta)
        page.wait_for_url(re.compile(r"[?&]project=" + beta))
        expect(page.locator("#workspace-table")).to_contain_text("BETA-1")
        expect(page.locator("#workspace-table")).not_to_contain_text("ALPHA-1")
        save_screen(page, folder, "project-picker-beta", theme)
        picker.select_option("all")
        page.wait_for_url(re.compile(r"[?&]project=all"))
        expect(page.locator("#workspace-table")).to_contain_text("ALPHA-1")
        open_project_page("/console/projects?lang=en", "projects-page")
        expect(page.locator("#projects-table")).to_contain_text("Alpha")
        expect(page.locator("#projects-table")).to_contain_text("Beta")
        expect(page.locator("#project-create")).to_be_visible()
        save_screen(page, folder, "project-list", theme)
        open_project_page(f"/console/projects/{alpha}?lang=en", "project-page")
        page.locator("#setting-export\\.permission").select_option("LEAD_ONLY")
        page.locator("#project-settings button[type=submit]").click()
        expect(page.locator("#notice")).to_contain_text("The settings were saved.")
        expect(page.locator("#setting-export\\.permission")).to_have_value("LEAD_ONLY")
        save_screen(page, folder, "project-detail", theme)
        page.locator("#setting-export\\.permission").select_option("OWNER_AFTER_APPROVAL")
        page.locator("#project-settings button[type=submit]").click()
        expect(page.locator("#notice")).to_contain_text("The settings were saved.")
        open_project_page(f"/console/project-members?project={alpha}&lang=en", "project-members-page")
        expect(page.locator("#members-table")).to_contain_text(manifest["leadEmail"])
        expect(page.locator("#member-add")).to_be_visible()
        expect(page.locator("#member-transfer")).to_be_visible()
        save_screen(page, folder, "project-members", theme)
        open_project_page(f"/console/project-members?project={alpha}&from={manifest['sellerId']}&to={manifest['leadId']}&lang=en", "project-members-page")
        expect(page.locator("#transfer-preview")).to_contain_text("listings of")
        save_screen(page, folder, "project-transfer-preview", theme)
        open_project_page(f"/console/project-brands?project={alpha}&lang=en", "project-brands-page")
        expect(page.locator("#brands-table")).to_contain_text("Alpha Brand")
        expect(page.locator("#brand-create")).to_be_visible()
        save_screen(page, folder, "project-brands", theme)
        open_project_page("/console/workspace/accounts?lang=en", "workspace-accounts")
        expect(page.locator("#account-create select[name=project]")).to_be_visible()
        expect(page.locator("#account-create select[name=brandId]")).to_be_visible()
        save_screen(page, folder, "project-accounts", theme)
        open_project_page("/console/projects?lang=vi", "projects-page", "vi")
        expect(page.locator("#project-create")).to_contain_text("Project mới")
        expect(page.locator("main")).not_to_contain_text("??")
    else:
        # a seller is in one project: the picker only names it, and the pages of the projects are not theirs
        expect(page.locator("#project-scope select")).to_have_count(0)
        expect(page.locator("#project-scope .lg-pill")).to_contain_text("Alpha")
        expect(page.locator("#workspace-table")).to_contain_text("ALPHA-1")
        expect(page.locator("#workspace-table")).not_to_contain_text("BETA-1")
        expect(page.locator(".app-side a[href='/console/projects']")).to_have_count(0)
        expect(page.locator(".app-side a[href^='/console/project-members']")).to_have_count(0)
        save_screen(page, folder, "project-picker-seller", theme)
        for path in ("/console/projects", "/console/project-members", "/console/project-brands"):
            response = page.goto(path + "?lang=en", wait_until="domcontentloaded")
            if response is None or response.status != 403:
                raise RuntimeError(f"A seller must not open {path}")
        response = page.goto(f"{WORKSPACE}/listings/{manifest['betaListing']}?lang=en", wait_until="domcontentloaded")
        if response is None or response.status != 404:
            raise RuntimeError("A seller must not see a listing of another project")


def rule_profile_screens(page, manifest, role, folder, theme):
    """The page "Hồ sơ rule" of one project (ADR-067) for one person in one theme. An OWNER reads the table, changes a level with a reason, adds and removes a mark of the allowlist (both are put
    back) and reads the listing page with the source and the level of each finding; a SELLER cannot open the page and has no menu entry."""
    def open_page_of(path, main, language="en"):
        response = page.goto(path, wait_until="domcontentloaded")
        if response is None or not response.ok:
            raise RuntimeError(f"Rule profile page failed: {path} ({None if response is None else response.status})")
        expect(page.locator(f"main#{main}")).to_be_visible()
        expect(page.locator("html")).to_have_attribute("lang", language)
        set_theme(page, theme)

    alpha = manifest["alpha"]
    title_rule = "listing-rules:ETSY:title_length"
    if role == "seller":
        expect(page.locator(".app-side a[href^='/console/rule-profile']")).to_have_count(0)
        response = page.goto(f"/console/rule-profile?project={alpha}&lang=en", wait_until="domcontentloaded")
        if response is None or response.status != 403:
            raise RuntimeError("A seller must not open the rule profile")
        return
    open_page_of(f"/console/rule-profile?project={alpha}&market=ETSY&lang=en", "rule-profile-page")
    expect(page.locator(".app-side a[href^='/console/rule-profile']").first).to_be_visible()
    table = page.locator("#rules-table")
    expect(table).to_contain_text("Title length")
    # a rule that was an ERROR of the ruleset with a secondary source is a Warning by default; the verified one stays an Error
    expect(table.locator(f"tr[data-rule='{title_rule}']")).to_have_attribute("data-level", "ERROR")
    expect(table.locator("tr[data-rule='listing-rules:ETSY:tag_count']")).to_have_attribute("data-level", "WARNING")
    expect(table.locator("tr[data-rule='listing-rules:ETSY:tag_length']")).to_contain_text("To review")
    expect(page.locator("#rules-trademark")).to_contain_text("Exact catalog mark")
    expect(page.locator("#rules-trademark")).to_contain_text("cannot be changed")
    save_screen(page, folder, "rule-profile-list", theme)
    open_page_of(f"/console/rule-profile?project={alpha}&market=ETSY&review=on&lang=en", "rule-profile-page")
    expect(page.locator("#rules-table tbody tr")).to_have_count(1)
    expect(page.locator("#rules-table")).to_contain_text("33%")
    save_element(page, page.locator("#rules-table"), folder, "rule-profile-review", theme, width=1700)
    open_page_of(f"/console/rule-profile?project={alpha}&lang=en", "rule-profile-page")
    table = page.locator("#rules-table")
    row = table.locator(f"tr[data-rule='{title_rule}']")
    row.locator("summary").click()
    row.locator("select[name=level]").select_option("WARNING")
    row.locator("input[name=reason]").fill("Alpha writes long titles on purpose")
    row.locator("button[type=submit]").click()
    expect(page.locator("#notice")).to_contain_text("Level saved")
    expect(page.locator(f"tr[data-rule='{title_rule}']")).to_have_attribute("data-level", "WARNING")
    expect(page.locator("#rules-history")).to_contain_text("Alpha writes long titles on purpose")
    save_element(page, page.locator("#rules-history"), folder, "rule-profile-history", theme, width=1500)
    # put it back, with its own line of history
    row = page.locator(f"tr[data-rule='{title_rule}']")
    row.locator("summary").click()
    row.locator("select[name=level]").select_option("ERROR")
    row.locator("input[name=reason]").fill("Back to the default")
    row.locator("button[type=submit]").click()
    expect(page.locator(f"tr[data-rule='{title_rule}']")).to_have_attribute("data-level", "ERROR")

    # a reason is required: the browser stops an empty one before the server is asked
    row = page.locator("tr[data-rule='listing-rules:ETSY:tag_count']")
    row.locator("summary").click()
    expect(row.locator("input[name=reason]")).to_have_attribute("required", "")

    page.locator("#allow-mark").fill("Qualmark")
    page.locator("#allow-reason").fill("Our own registered brand")
    page.locator("#rules-allow button[type=submit]").first.click()
    expect(page.locator("#notice")).to_contain_text("Mark added")
    expect(page.locator("#rules-allow-table")).to_contain_text("Qualmark")
    save_element(page, page.locator("#rules-allow"), folder, "rule-profile-allowlist", theme)
    entry = page.locator("#rules-allow-table tr[data-active=true]").first
    entry.locator("summary").click()
    entry.locator("input[name=reason]").fill("Not needed any more")
    entry.locator("button[type=submit]").click()
    expect(page.locator("#notice")).to_contain_text("Mark removed")
    expect(page.locator("#rules-allow-table tr[data-active=true]")).to_have_count(0)

    open_page_of(f"{WORKSPACE}/listings/{manifest['listing']}?lang=en", "workspace-detail")
    table = page.locator("#audit-table")
    expect(table).to_contain_text("Marketplace policy")
    expect(table.locator(".rule-level-note").first).to_contain_text("Ruleset level: Error")
    save_element(page, page.locator("#audit-findings"), folder, "rule-profile-listing", theme)

    open_page_of(f"/console/rule-profile?project={alpha}&lang=vi", "rule-profile-page", "vi")
    expect(page.locator("#rules-table")).to_contain_text("Độ dài tiêu đề")
    expect(page.locator("main")).to_contain_text("Mức hiệu lực")
    expect(page.locator("main")).not_to_contain_text("??")
    save_screen(page, folder, "rule-profile-vi", theme)


def listing_page_screens(page, manifest, folder, theme, drive):
    """The unified page of one listing (ADR-068) for a SELLER in one theme. With drive (the first run, light) the whole flow is driven and checked; the other run opens the same page, types, tests and takes the picture."""
    first = manifest["listing"]
    path = f"{WORKSPACE}/listings/{first}?nav=1"

    def open_listing(address, language="en"):
        response = page.goto(address + ("&" if "?" in address else "?") + f"lang={language}", wait_until="domcontentloaded")
        if response is None or not response.ok:
            raise RuntimeError(f"Listing page failed: {address} ({None if response is None else response.status})")
        expect(page.locator("main#workspace-listing")).to_be_visible()
        expect(page.locator("html")).to_have_attribute("lang", language)
        set_theme(page, theme)

    def type_and_test(text):
        title = page.locator('input[name="v.title"]')
        title.fill(text)
        expect(page.locator("#listing-form")).to_have_attribute("data-dirty", "true")
        page.keyboard.press("Tab")  # leaving the field asks for the test of the unsaved text (debounced)
        expect(page.locator("#findings-draft")).to_be_visible(timeout=15000)
        return title.get_attribute("id")

    open_listing(path)
    expect(page.locator("#listing-brand")).to_contain_text("Zeta Brand")
    expect(page.locator("#listing-facts")).to_contain_text("Alpha")
    expect(page.locator("#findings-panel .lg-fentry").first).to_be_visible()
    expect(page.locator("#findings-panel .lg-feedback").first).to_be_visible()
    expect(page.locator("#listing-prev")).to_have_count(0)
    expect(page.locator("#listing-next")).to_be_visible()
    title_id = type_and_test("Zorvex travel mug" if drive else "Zorvex travel mug with a lid")
    # a test of text that is not saved says so, offers no feedback, and puts a line under the input it is about
    expect(page.locator("#findings-draft")).to_contain_text("not saved")
    expect(page.locator("#findings-panel .lg-feedback")).to_have_count(0)
    expect(page.locator("#findings-panel")).to_contain_text("Zorvex")
    expect(page.locator(f"#ff-{title_id} .lg-field-findings__item").first).to_be_visible()
    save_screen(page, folder, "workspace-listing", theme)
    if not drive:
        return

    # a click on a finding goes to its words
    goto = page.locator("#findings-panel .lg-fentry", has=page.locator('[data-rule="watchlist_match"]')).locator("[data-goto]").first
    goto.click()
    focused = page.evaluate("[document.activeElement.name, document.activeElement.selectionStart, document.activeElement.selectionEnd]")
    if focused != ["v.title", 0, 6]:
        raise RuntimeError(f"The finding did not select its words: {focused}")
    # Ctrl+S saves, and the scroll and the field are kept
    page.evaluate("window.scrollTo(0, 120)")
    page.keyboard.press("Control+s")
    expect(page.locator("#notice")).to_be_visible(timeout=15000)
    expect(page.locator("#listing-form")).not_to_have_attribute("data-dirty", "true")
    expect(page.locator('input[name="v.title"]')).to_have_value("Zorvex travel mug")
    # the module that puts the scroll and the field back runs when the page has loaded: wait for it, never for a fixed time
    try:
        page.wait_for_function("window.scrollY >= 60", timeout=8000)
        page.wait_for_function(f"document.activeElement && document.activeElement.id === '{title_id}'", timeout=8000)
    except Exception as error:
        raise RuntimeError(f"The scroll position and the field were not kept after the save (scrollY {page.evaluate('window.scrollY')}, field {page.evaluate('document.activeElement.id')})") from error
    # the saved text has a finding, and the person says it is a false positive
    finding = page.locator("#findings-panel .lg-fentry", has=page.locator('[data-rule="watchlist_match"]')).first
    expect(finding).to_be_visible()
    finding.locator('button[value="FALSE_POSITIVE"]').click()
    expect(finding.locator('button[value="FALSE_POSITIVE"]')).to_have_attribute("aria-pressed", "true")
    # the next listing of the list that was opened, and back
    page.locator("#listing-next").click()
    expect(page.locator("main#workspace-listing h1")).to_have_text("LP-200")
    expect(page.locator("#listing-prev")).to_be_visible()
    page.locator("#listing-prev").click()
    expect(page.locator("main#workspace-listing h1")).to_have_text("LP-100")
    # Vietnamese, and a narrow window: the column of findings goes below the form
    open_listing(path, "vi")
    expect(page.locator("#listing-save")).to_have_text("Lưu")
    expect(page.locator("#listing-check")).to_have_text("Kiểm thử")
    open_listing(path)
    page.set_viewport_size({"width": 600, "height": 900})
    form_box = page.locator("#listing-form").bounding_box()
    aside_box = page.locator("#listing-aside").bounding_box()
    if aside_box["y"] < form_box["y"] + form_box["height"] - 5:
        raise RuntimeError("On a narrow window the findings should be below the form")
    page.set_viewport_size(VIEWPORT)


def families_screens(page, manifest, folder, theme, drive):
    """The list by family and the page of a family (ADR-069) for a SELLER in one theme. With drive (the first run, light) the whole flow is driven and checked; the other run opens the same pages and takes the pictures."""
    family = manifest["family"]
    path = f"{WORKSPACE}/families/{family}"

    def open_family(address, language="en"):
        response = page.goto(address + ("&" if "?" in address else "?") + f"lang={language}", wait_until="domcontentloaded")
        if response is None or not response.ok:
            raise RuntimeError(f"Family page failed: {address} ({None if response is None else response.status})")
        expect(page.locator("main#workspace-family")).to_be_visible()
        expect(page.locator("html")).to_have_attribute("lang", language)
        set_theme(page, theme)

    # the list: a row for the family, and its children under it when it is opened
    response = page.goto(f"{WORKSPACE}?view=family&lang=en", wait_until="domcontentloaded")
    if response is None or not response.ok:
        raise RuntimeError("The list by family failed")
    expect(page.locator("main#workspace-page")).to_be_visible()
    set_theme(page, theme)
    row = page.locator(f"tr[data-root='{family}']")
    expect(row).to_be_visible()
    expect(row).to_contain_text("4 children")
    expect(page.locator("tr[data-child-of]")).to_have_count(0)
    row.locator("[data-family-toggle]").click()
    expect(page.locator(f"tr[data-child-of='{family}']")).to_have_count(4, timeout=15000)
    expect(row.locator("[data-family-toggle]")).to_have_attribute("aria-expanded", "true")
    save_screen(page, folder, "workspace-families-list", theme)
    if drive:
        row.locator("[data-family-toggle]").click()
        expect(page.locator(f"tr[data-child-of='{family}']").first).to_be_hidden()
        page.goto(f"{WORKSPACE}?view=rows&lang=en", wait_until="domcontentloaded")
        expect(page.locator("tr[data-root]")).to_have_count(0)
        page.goto(f"{WORKSPACE}?view=family&lang=en", wait_until="domcontentloaded")

    open_family(path)
    expect(page.locator("#family-facts")).to_contain_text("Zeta Brand")
    expect(page.locator("#family-grid tbody tr")).to_have_count(5)
    expect(page.locator("#family-grid thead").get_by_text("Common").first).to_be_visible()
    # a template of text for a column: preview, then put into the grid
    page.select_option("#family-pattern-key", "item_name")
    page.fill("#family-pattern-template", "{base} - {color} {size}")
    page.click("#family-pattern-preview")
    expect(page.locator("#family-preview")).to_be_visible()
    expect(page.locator("#family-preview-count")).to_contain_text("4 cell(s) would change.")
    expect(page.locator("#family-preview-table")).to_contain_text("Plain mug - Red S1")
    page.click("#family-preview-apply")
    expect(page.locator("#notice")).to_contain_text("Put the values into 4 cell(s)")
    first_child = manifest["children"][0]
    expect(page.locator(f"input[name='v.{first_child}.item_name']")).to_have_value("Plain mug - Red S1")
    expect(page.locator("#family-grid .lg-fam-edited").first).to_be_visible()
    # a title with the project's mark, in the second child, then "Test": the cell is marked with a word and a shape
    title = page.locator(f"input[name='v.{manifest['children'][1]}.item_name']")
    title.fill("Zorvex travel mug blue")
    page.click("#family-check")
    expect(page.locator("#family-draft")).to_be_visible(timeout=15000)
    expect(page.locator("#family-draft")).to_contain_text("not saved")
    marked = page.locator("#family-grid .lg-fam-cell--severe")
    expect(marked.first).to_be_visible()
    expect(marked.first.locator(".lg-fam-mark")).to_contain_text("Error")
    expect(page.locator("#family-rules-table")).to_contain_text("1 listing(s)")
    save_screen(page, folder, "workspace-family", theme)
    if not drive:
        return

    # the summary of findings shows only the rows that have the rule
    page.locator("[data-rule-filter]").first.click()
    expect(page.locator("#family-grid tbody tr:visible")).to_have_count(1)
    page.locator("[data-rule-filter]").first.click()
    expect(page.locator("#family-grid tbody tr:visible")).to_have_count(5)
    # a long cell opens in the drawer and writes back
    description = page.locator(f"textarea[name='v.{first_child}.product_description']")
    description.locator("xpath=following-sibling::button[@data-cell-open]").click()
    expect(page.locator("#family-cell-drawer")).to_be_visible()
    page.fill("#family-cell-text", "A new description written in the drawer.")
    page.click("#family-cell-done")
    expect(description).to_have_value("A new description written in the drawer.")
    # the cell that has the focus can be copied to the whole family
    page.locator(f"input[name='v.{first_child}.quantity']").focus()
    expect(page.locator("#family-cell-apply")).to_be_enabled()
    page.click("#family-cell-apply")
    expect(page.locator("#family-preview")).to_be_visible()
    page.click("#family-preview-cancel")
    expect(page.locator("#family-preview")).to_have_count(0)
    page.wait_for_load_state("load")
    # the modules of the page (which hold Ctrl+S) run when it has loaded: wait for the one that puts the buttons of long cells in
    expect(page.locator("#family-grid .lg-fam-open").first).to_be_visible()
    # Ctrl+S saves the whole family: every row that changed, one save
    page.keyboard.press("Control+s")
    try:
        expect(page.locator("#notice")).to_be_visible(timeout=15000)
    except AssertionError as error:
        raise RuntimeError(f"The save of the family with Ctrl+S gave no notice (address {page.url}, error: {page.locator('#error').all_inner_texts()}, conflict: {page.locator('#family-conflict').count()})") from error
    expect(page.locator("#notice")).to_contain_text("listing(s) written")
    # Vietnamese, and a narrow window: the page does not scroll sideways (the grid scrolls inside its own frame)
    open_family(path, "vi")
    expect(page.locator("#family-save")).to_have_text("Lưu cả bộ")
    expect(page.locator("#family-check")).to_have_text("Kiểm thử")
    open_family(path)
    page.set_viewport_size({"width": 600, "height": 900})
    overflow = page.evaluate("document.documentElement.scrollWidth - window.innerWidth")
    if overflow > 1:
        raise RuntimeError(f"On a narrow window the page of the family scrolls sideways by {overflow}px")
    page.set_viewport_size(VIEWPORT)


def families_before_screens(page, manifest, folder, theme):
    """The list and the page of the parent of a family with the families OFF: the "before" pictures."""
    for address, main, name in ((f"{WORKSPACE}", "workspace-page", "workspace-families-before-list"),
                                (f"{WORKSPACE}/listings/{manifest['family']}", "workspace-detail", "workspace-families-before-detail")):
        response = page.goto(address + "?lang=en", wait_until="domcontentloaded")
        if response is None or not response.ok:
            raise RuntimeError(f"The page failed: {address}")
        expect(page.locator(f"main#{main}")).to_be_visible()
        set_theme(page, theme)
        save_screen(page, folder, name, theme)


def listing_page_before_screens(page, manifest, folder, theme):
    """The detail page and the editor of one listing with the unified page OFF: the "before" pictures."""
    for address, main, name in ((f"{WORKSPACE}/listings/{manifest['listing']}", "workspace-detail", "workspace-listing-before-detail"),
                                (f"{WORKSPACE}/listings/{manifest['listing']}/edit", "workspace-edit", "workspace-listing-before-edit")):
        response = page.goto(address + "?lang=en", wait_until="domcontentloaded")
        if response is None or not response.ok:
            raise RuntimeError(f"The page failed: {address}")
        expect(page.locator(f"main#{main}")).to_be_visible()
        set_theme(page, theme)
        save_screen(page, folder, name, theme)


def rule_profile_before_screens(page, manifest, folder, theme):
    """The listing page with the rule profiles OFF: the "before" picture of the findings table."""
    response = page.goto(f"{WORKSPACE}/listings/{manifest['listing']}?lang=en", wait_until="domcontentloaded")
    if response is None or not response.ok:
        raise RuntimeError("The listing page failed")
    expect(page.locator("main#workspace-detail")).to_be_visible()
    set_theme(page, theme)
    expect(page.locator("#audit-table")).to_be_visible()
    expect(page.locator("#audit-table .rule-source")).to_have_count(0)
    save_element(page, page.locator("#audit-findings"), folder, "rule-profile-listing-before", theme)


def before_screens(page, folder, theme):
    """The two pages that the projects change, with the projects off (ADR-066): the list and the accounts page."""
    for path, main, name in ((f"{WORKSPACE}?lang=en", "workspace-page", "workspace-before"), (f"{WORKSPACE}/accounts?lang=en", "workspace-accounts", "workspace-accounts-before")):
        response = page.goto(path, wait_until="domcontentloaded")
        if response is None or not response.ok:
            raise RuntimeError(f"Page failed: {path}")
        expect(page.locator(f"main#{main}")).to_be_visible()
        expect(page.locator("#project-scope")).to_have_count(0)
        set_theme(page, theme)
        save_screen(page, folder, name, theme)


def menu_screens(page, manifest, role, folder, theme):
    """console-menu-<mode>-<role>: the home page with its menu, in the mode of the server.

    classic: the Sheet tools (bulk check, edit, re-audit, history) are in the menu and their paths answer. workspace: they are not in the menu and their
    paths are 404, the quick check stays and the workspace entries come first. Nothing is saved."""
    mode = manifest["mode"]
    for lang in ("en",):
        response = page.goto("/console?lang=en", wait_until="domcontentloaded")
        if response is None or not response.ok:
            raise RuntimeError(f"Console home failed for {role}")
        expect(page.locator("html")).to_have_attribute("lang", lang)
        set_theme(page, theme)
        nav = page.locator(".app-nav")
        expect(nav).to_be_visible()
        sheet_links = page.locator(", ".join(f"a.app-nav__link[href='{path}']" for path in SHEET_PATHS))
        if mode == "workspace":
            expect(sheet_links).to_have_count(0)
            expect(page.locator("a.app-nav__link[href='/console/workspace/new']")).to_have_count(1)
            expect(page.locator("a.app-nav__link[href='/console/workspace/export']")).to_have_count(1)
            expect(page.locator("a.app-nav__link[href='/console/check']")).to_have_count(1)
            expect(page.locator("a.app-nav__link[href='/console/workspace/accounts']")).to_have_count(1 if role == "admin" else 0)
            expect(page.locator("a.app-nav__link[href='/console/workspace/import']")).to_have_count(1 if role == "admin" else 0)
            first = nav.locator("a.app-nav__link").nth(1)
            expect(first).to_have_attribute("href", "/console/workspace")
        else:
            expect(sheet_links).to_have_count(len(SHEET_PATHS))
            expect(page.locator("a.app-nav__link[href='/console/workspace/new']")).to_have_count(0)
        save_screen(page, folder, f"console-menu-{mode}-{role}", theme)
    # the paths: reachable in the classic console, not found in the workspace one
    for path in SHEET_PATHS:
        status = page.goto(path, wait_until="domcontentloaded").status
        if (status == 404) != (mode == "workspace"):
            raise RuntimeError(f"{path} answered {status} in the {mode} console")


# the lockup images a person sees: offsetParent is null for an image that is not drawn, or that sits in a part that is not
LOCKUPS_SHOWN = """() => [...document.querySelectorAll('.lg-lockup img')].filter((img) => img.offsetParent !== null)
    .map((img) => ({file: (img.currentSrc || img.src).split('?')[0].split('/').pop(), loaded: img.complete && img.naturalWidth > 0}))"""


def logo_checks(page, scheme, signed_in, problems):
    """UX-16 of PREVIEW-2: one lockup image on the page, loaded, in the file of the theme in force, for each choice of the theme picker; on paper the cobalt file.

    "scheme" is the theme of the system (prefers-color-scheme of the context). Signed out: the sign-in page and the page of a sign-in link (no token); signed in:
    the home page with its sidebar (the sidebar is not printed, so paper is checked on the first two only). A problem is added to "problems", so one run lists
    every case. Nothing is saved but the choice of the theme, in the browser."""
    pages = (("/console?lang=en", ".app-side"),) if signed_in else (("/login?lang=en", "main.lg-auth"), ("/login/verify?lang=en", "main.lg-auth"))
    for path, part in pages:
        response = page.goto(path, wait_until="load")
        if response is None or not response.ok:
            raise RuntimeError(f"Page failed: {path}")
        expect(page.locator(part).first).to_be_visible()
        for choice in ("system", "light", "dark"):
            page.locator("#console-theme").select_option(choice)
            chosen = page.evaluate("() => document.documentElement.getAttribute('data-console-theme')")
            if chosen != (None if choice == "system" else choice):
                raise RuntimeError(f"{path}: the theme picker set {chosen!r} for {choice}")
            dark = choice == "dark" or (choice == "system" and scheme == "dark")
            expected = "lockup-horizontal-reverse.svg" if dark else "lockup-horizontal.svg"
            shown = page.evaluate(LOCKUPS_SHOWN)
            if len(shown) != 1 or shown[0] != {"file": expected, "loaded": True}:
                problems.append(f"{path}, system {scheme}, theme {choice}: expected one {expected}, saw {shown}")
            if not signed_in:
                page.emulate_media(media="print")
                printed = page.evaluate(LOCKUPS_SHOWN)
                page.emulate_media(media="screen")
                if len(printed) != 1 or printed[0] != {"file": "lockup-horizontal.svg", "loaded": True}:
                    problems.append(f"{path} on paper, system {scheme}, theme {choice}: expected one lockup-horizontal.svg, saw {printed}")


def components_screens(page, folder, theme, language, interact):
    """The style guide of the component library (ADR-065) in one language and theme; the first run of a language also drives the parts."""
    response = page.goto(f"/console/_components?lang={language}", wait_until="domcontentloaded")
    if response is None or not response.ok:
        raise RuntimeError("The style guide did not open: is listing-guard.console.style-guide.enabled on, and is the account an ADMIN?")
    expect(page.locator("main#style-guide")).to_be_visible()
    expect(page.locator("html")).to_have_attribute("lang", language)
    set_theme(page, theme)
    for section in ("sg-header", "sg-chips", "sg-kpi", "sg-tabs", "sg-empty", "sg-list", "sg-overlay", "sg-review", "sg-charts"):
        expect(page.locator(f"#{section}")).to_be_visible()
    # every state is a word as well as a shape: each chip has text
    for chip in page.locator("#sg-chips .lg-pill").all():
        if not chip.inner_text().strip():
            raise RuntimeError("A status chip has no word")
    # a chart has its numbers in a table
    expect(page.locator("#sg-line-table")).to_be_attached()
    expect(page.locator("#sg-columns-table")).to_be_attached()
    if interact:
        drive_components(page, language)
    # the style guide is one long page: the picture takes all of it (up to 6,000 px)
    save_screen(page, folder, f"components-{language}", theme, max_height=6000)


def drive_components(page, language):
    # selection: the page, then every row that matches the filter
    rows = page.locator("#sg-table input[data-select-row]")
    count = rows.count()
    # the count says what the bar's own attribute says (in the language of the page): the script holds no sentence either
    expect(page.locator("[data-selection-count]")).to_have_text(page.locator("[data-selection-bar]").get_attribute("data-i18n-none"))
    page.locator("#sg-table input[data-select-all]").check()
    expect(page.locator("[data-selection-bar]")).to_have_class(re.compile("lg-bulkbar--active"))
    expect(page.locator("[data-selection-count]")).to_contain_text(str(count))
    expect(page.locator("[data-selection-more]")).to_be_visible()
    page.locator("[data-select-filter]").click()
    expect(page.locator("[data-selection-count]")).to_contain_text("1284")
    expect(page.locator("[data-select-filter-input]")).to_be_enabled()
    rows.first.uncheck()
    expect(page.locator("[data-select-filter-input]")).to_be_disabled()
    expect(page.locator("#sg-table input[data-select-all]")).not_to_be_checked()
    page.locator("[data-select-clear]").click()
    expect(page.locator("#sg-table input[data-select-row]:checked")).to_have_count(0)
    # the filter bar keeps its state in the address and swaps the results only
    page.locator("#sg-filters input[type=search]").fill("mug")
    page.wait_for_url(re.compile(r"[?&]q=mug"))
    expect(page.locator("#sg-filters input[type=search]")).to_have_value("mug")
    # a dialog: focus goes in, Escape closes it, focus comes back to the button
    opener = page.locator("#sg-open-dialog")
    opener.click()
    expect(page.locator("#sg-dialog")).to_be_visible()
    if not page.evaluate("document.getElementById('sg-dialog').contains(document.activeElement)"):
        raise RuntimeError("The dialog did not take the focus")
    page.keyboard.press("Escape")
    expect(page.locator("#sg-dialog")).to_be_hidden()
    expect(opener).to_be_focused()
    page.locator("#sg-open-drawer").click()
    expect(page.locator("#sg-drawer")).to_be_visible()
    page.locator("#sg-drawer [data-dialog-close]").first.click()
    expect(page.locator("#sg-drawer")).to_be_hidden()
    # a toast goes away on its button
    toast = page.locator("#sg-overlay .lg-banner--info")
    toast.locator("[data-toast-dismiss]").click()
    expect(toast).to_have_count(0)
    # the shortcuts: the slash key puts the focus in the search box, the question mark opens the list
    page.locator("main").click(position={"x": 4, "y": 4})
    page.keyboard.press("/")
    expect(page.locator("#sg-filters input[type=search]")).to_be_focused()
    page.keyboard.press("Escape")
    page.keyboard.press("?")
    expect(page.locator("#sg-shortcuts")).to_be_visible()
    page.keyboard.press("Escape")
    expect(page.locator("#sg-shortcuts")).to_be_hidden()
    # leave the search box empty again for the picture
    page.locator("#sg-filters input[type=search]").fill("")
    page.wait_for_timeout(600)


def axe_check(page, label):
    """With LG_AXE_PATH (a copy of axe-core installed for the session, never in the repository) the page is checked with axe: a serious or critical violation is an error."""
    path = os.environ.get("LG_AXE_PATH")
    if not path:
        return
    page.add_script_tag(path=path)
    found = page.evaluate("axe.run(document, { resultTypes: ['violations'] }).then(r => r.violations.filter(v => v.impact === 'serious' || v.impact === 'critical')"
                          ".map(v => ({ id: v.id, impact: v.impact, nodes: v.nodes.slice(0, 3).map(n => n.target.join(' ')) })))")
    if found:
        raise RuntimeError(f"axe found serious or critical violations on {label}: {found}")
    print(f"axe: no serious or critical violation on {label}")


def review_screens(owner, seller, manifest, folder):
    """The review workflow (ADR-072): the queue empty and with a set, the page of the set with its differences, a comment written from a cell with the keys, the set sent
    back as the seller finds it, the approval, and the export dialog with a row nobody approved. One run, both themes taken at each stage before the stage is driven."""
    family = manifest["family"]
    set_path = f"{WORKSPACE}/families/{family}"
    queue_path = f"{WORKSPACE}/review"
    review_path = f"{queue_path}/{family}"

    def go(page, address, main):
        response = page.goto(address, wait_until="domcontentloaded")
        if response is None or not response.ok:
            raise RuntimeError(f"Review page failed ({None if response is None else response.status}): {address}")
        expect(page.locator(main)).to_be_visible()
        expect(page.locator("html")).to_have_attribute("lang", "vi")

    def no_sideways_scroll(page, name):
        for width in (1280, 1024, 390):
            page.set_viewport_size({"width": width, "height": 844})
            overflow = page.evaluate("document.documentElement.scrollWidth - window.innerWidth")
            page.set_viewport_size(VIEWPORT)
            if overflow > 1:
                raise RuntimeError(f"{name} scrolls sideways by {overflow}px at {width}")

    def shot(page, name, main, path, narrow=False):
        for theme in ("light", "dark"):
            go(page, f"{path}{'&' if '?' in path else '?'}lang=vi", main)
            set_theme(page, theme)
            save_screen(page, folder, f"workspace-review-{name}", theme, width=1440)
            axe_check(page, f"review {name} {theme}")
            if narrow:
                save_screen(page, folder, f"workspace-review-{name}-narrow", theme, width=390)
                if theme == "light":
                    for width in (1280, 1024):
                        save_screen(page, folder, f"workspace-review-{name}-w{width}", theme, width=width)
            no_sideways_scroll(page, name)

    def asks_first(page, opener, dialog, name):
        """A confirmation of its own dialog, in both themes: it opens from its button, Esc closes it and the button has the focus again."""
        for theme in ("light", "dark"):
            set_theme(page, theme)
            opener.click()
            expect(page.locator(dialog)).to_be_visible()
            save_screen(page, folder, f"workspace-review-{name}", theme, max_height=1000, width=1440)
            axe_check(page, f"review {name} {theme}")
            page.keyboard.press("Escape")
            expect(page.locator(dialog)).to_be_hidden()
            expect(opener).to_be_focused()

    shot(owner, "queue-empty", "main#review-queue", queue_path, narrow=True)
    expect(owner.locator("#review-empty")).to_be_visible()

    shot(seller, "set-draft", "main#workspace-family", set_path)
    # sending the chosen rows of the list asks first, and says how many sets go
    go(seller, f"{WORKSPACE}?view=family&lang=vi", "main#workspace-page")
    seller.locator("#workspace-table tbody tr", has_text="MUG-P").first.locator("input[data-select-row]").check()
    seller.locator("#bulk-review").click()
    expect(seller.locator("#review-send-confirm")).to_have_text("Gửi duyệt 1 bộ")
    seller.keyboard.press("Escape")
    asks_first(seller, seller.locator("#bulk-review"), "#review-send-dialog", "list-send-dialog")
    go(seller, f"{set_path}?lang=vi", "main#workspace-family")
    seller.locator("#family-review #review-send").click()
    expect(seller.locator("#notice")).to_be_visible()
    expect(seller.locator("#review-withdraw")).to_be_visible()

    shot(owner, "queue", "main#review-queue", queue_path, narrow=True)
    shot(owner, "set", "main#review-set", review_path, narrow=True)

    go(owner, f"{review_path}?lang=vi", "main#review-set")
    set_theme(owner, "light")
    # the keys: j goes to a row, c writes about its cell, Esc closes the box
    owner.wait_for_load_state("load")
    owner.keyboard.press("j")
    expect(owner.locator("#review-grid tr[data-row]").first).to_be_focused()
    owner.keyboard.press("c")
    expect(owner.locator("#review-cell-dialog")).to_be_visible()
    owner.keyboard.press("Escape")
    expect(owner.locator("#review-cell-dialog")).to_be_hidden()
    # a cell opens the box; what is written is kept on that cell
    owner.locator("#review-grid tr[data-row]").nth(1).locator('td a[data-note-column="item_name"]').click()
    expect(owner.locator("#review-cell-dialog")).to_be_visible()
    owner.locator("#review-cell-text").fill("Ghi rõ dung tích trong tiêu đề.")
    for theme in ("light", "dark"):
        set_theme(owner, theme)
        save_screen(owner, folder, "workspace-review-cell-dialog", theme, max_height=1000, width=1440)
        axe_check(owner, f"review cell dialog {theme}")
    owner.locator("#review-cell-send").click()
    expect(owner.locator("#review-comments .lg-threads__item")).to_have_count(1)
    # a sentence is kept for the project; deleting it asks first
    owner.locator("#review-sentences summary").click()
    owner.locator("#review-sentence-new").fill("Ghi rõ dung tích trong tiêu đề.")
    owner.locator("#review-sentence-save").click()
    expect(owner.locator("#notice")).to_be_visible()
    owner.locator("#review-sentences").evaluate("element => element.open = true")
    remove = owner.locator("#review-sentences button[data-dialog-open='review-sentence-dialog']")
    asks_first(owner, remove, "#review-sentence-dialog", "sentence-dialog")
    expect(owner.locator("#review-sentence-dialog [data-confirm-text]")).to_have_text("Ghi rõ dung tích trong tiêu đề.")
    owner.wait_for_load_state("load")
    owner.keyboard.press("r")
    expect(owner.locator("#review-changes-dialog")).to_be_visible()
    owner.locator("#review-changes-confirm").click()
    expect(owner.locator("#notice")).to_be_visible()

    shot(seller, "set-sent-back", "main#workspace-family", set_path, narrow=True)
    shot(seller, "notices", "main#review-notices", f"{WORKSPACE}/notifications")
    go(seller, f"{set_path}?lang=vi", "main#workspace-family")
    expect(seller.locator("#review-sent-back")).to_be_visible()
    seller.locator("#review-next-comment").click()
    expect(seller.locator("td.lg-cell-target")).to_have_count(1)
    seller.locator("#review-comments .lg-threads__item button", has_text="Đánh dấu đã sửa").first.click()
    expect(seller.locator("#notice")).to_be_visible()
    seller.locator("#family-review #review-send").click()
    expect(seller.locator("#review-withdraw")).to_be_visible()

    go(owner, f"{review_path}?lang=vi", "main#review-set")
    owner.wait_for_load_state("load")
    owner.keyboard.press("a")
    expect(owner.locator("#review-approve-dialog")).to_be_visible()
    owner.locator("#review-approve-confirm").click()
    expect(owner.locator("#notice")).to_be_visible()

    # the seller changes one child after the approval: it waits again, and the export holds it back
    go(seller, f"{set_path}?lang=vi", "main#workspace-family")
    seller.locator(f"#row-{manifest['child']} input[name$='.item_name']").fill("Plain mug Red S1, 11 oz")
    seller.locator("#family-save").click()
    expect(seller.locator("#notice")).to_be_visible()
    expect(seller.locator("#family-review-pending")).to_be_visible()
    shot(seller, "set-changed", "main#workspace-family", set_path)
    # the audit of the child that was saved is made by the test every second; the export is read after it is
    time.sleep(3)
    export_path = f"{WORKSPACE}/families/export?member={family}&scope=WHOLE"
    shot(seller, "export-held", "main#family-export-page", export_path)
    # the file takes the four rows that are approved as they are, and not the one that changed
    go(seller, f"{export_path}&lang=vi", "main#family-export-page")
    seller.locator("#fexport-medium input[value='TXT']").check()
    expect(seller.locator("#fexport-go")).to_contain_text("4", timeout=15000)
    with seller.expect_download() as download:
        seller.locator("#fexport-go").click()
    if not download.value.suggested_filename.endswith(".txt"):
        raise RuntimeError("The export did not make a text file")
    # the other pages the review changed, with it on: the set exported with a change that waits, in the list, the screen of changes and the rest
    shot(seller, "list-family", "main#workspace-page", f"{WORKSPACE}?view=family")
    shot(seller, "list-rows", "main#workspace-page", f"{WORKSPACE}?view=rows")
    shot(seller, "changes", "main#changes-page", f"{WORKSPACE}/changes", narrow=True)
    shot(seller, "etsy-listing", "main#workspace-listing", f"{WORKSPACE}/listings/{manifest['listing']}", narrow=True)
    shot(owner, "project-settings", "main#project-page", f"/console/projects/{manifest['alpha']}")
    go(seller, f"{export_path}&lang=vi", "main#family-export-page")
    expect(seller.locator("#fexport-held [data-held-send]")).to_have_count(1)
    seller.locator("#fexport-held [data-held-send]").click()
    expect(seller.locator("main#workspace-family #review-send")).to_be_visible()
    seller.locator("#family-review #review-send").click()
    expect(seller.locator("#review-withdraw")).to_be_visible()
    shot(owner, "set-diff", "main#review-set", review_path, narrow=True)
    expect(owner.locator("#review-grid .lg-cell-diff del")).to_contain_text("Plain mug Red S1")


def variations_before_screens(page, manifest, folder, theme):
    """The page of the posted family with the variations OFF: the "before" picture of ADR-070."""
    response = page.goto(f"{WORKSPACE}/families/{manifest['family']}?lang=en", wait_until="domcontentloaded")
    if response is None or not response.ok:
        raise RuntimeError("The page of the family failed")
    expect(page.locator("main#workspace-family")).to_be_visible()
    expect(page.locator("#family-add")).to_have_count(0)
    set_theme(page, theme)
    save_screen(page, folder, "workspace-variations-before-family", theme)


def variations_owner_screens(page, manifest, folder, theme, drive):
    """The SKU patterns of project Alpha, written by an OWNER (ADR-070 §2), and the screen of changes of a project that has nothing to export."""
    alpha = manifest["alpha"]
    response = page.goto(f"/console/projects/{alpha}/sku-patterns?lang=en", wait_until="domcontentloaded")
    if response is None or not response.ok:
        raise RuntimeError("The page of the SKU patterns failed")
    expect(page.locator("main#sku-pattern-page")).to_be_visible()
    set_theme(page, theme)
    # a pattern with a problem: the problems are said right under the field, all of them, and nothing is saved
    page.fill("#sku-parent", "")
    page.click("button[data-sku-token='{BRAND}'][data-sku-target='sku-parent']")
    page.fill("#sku-parent", "{BRAND}{FOO}{SEQ:0}")
    expect(page.locator("#sku-parent-problems")).to_contain_text("{FOO}", timeout=15000)
    expect(page.locator("#sku-parent-problems")).to_contain_text("{SEQ:0}")
    save_screen(page, folder, "workspace-variations-patterns-error", theme)
    # the chips and the example fill a good pattern and the next three SKUs show
    page.click("button[data-sku-example][data-sku-target='sku-parent']")
    page.click("button[data-sku-example][data-sku-target='sku-child']")
    expect(page.locator("#sku-parent-problems")).to_have_count(0, timeout=15000)
    expect(page.locator("#sku-preview-parents li")).to_have_count(3, timeout=15000)
    expect(page.locator("#sku-preview-children li")).to_have_count(3)
    expect(page.locator("#sku-preview-parents")).to_contain_text("ZB")
    save_screen(page, folder, "workspace-variations-patterns", theme)
    axe_check(page, "the SKU patterns")
    page.click("#sku-tokens-open")
    expect(page.locator("#sku-tokens-drawer")).to_be_visible()
    if not page.evaluate("document.getElementById('sku-tokens-drawer').contains(document.activeElement)"):
        raise RuntimeError("The drawer of the tokens did not take the focus")
    expect(page.locator("#sku-tokens-table")).to_contain_text("{SEQ:2}")
    save_screen(page, folder, "workspace-variations-tokens", theme)
    page.keyboard.press("Escape")
    expect(page.locator("#sku-tokens-drawer")).to_be_hidden()
    expect(page.locator("#sku-tokens-open")).to_be_focused()
    # the empty screen: the other project has nothing to export (it says why, and what comes next)
    response = page.goto(f"{WORKSPACE}/changes?project={manifest['beta']}&lang=en", wait_until="domcontentloaded")
    if response is None or not response.ok:
        raise RuntimeError("The screen of changes failed")
    expect(page.locator("main#changes-page")).to_be_visible()
    set_theme(page, theme)
    expect(page.locator("#changes-empty")).to_contain_text("No changes left to export")
    save_screen(page, folder, "workspace-variations-changes-empty", theme)
    save_screen(page, folder, "workspace-variations-changes-empty-narrow", theme, width=390)
    axe_check(page, "the empty screen of changes")


def variations_seller_screens(page, manifest, folder, theme, drive):
    """A SELLER works on a family that was posted (ADR-070). With drive (the last run, light) the children are added and the changes are exported; the other run takes the pictures first."""
    family = manifest["family"]
    path = f"{WORKSPACE}/families/{family}"

    def open_family(language="en"):
        response = page.goto(f"{path}?lang={language}", wait_until="domcontentloaded")
        if response is None or not response.ok:
            raise RuntimeError(f"Family page failed ({None if response is None else response.status})")
        expect(page.locator("main#workspace-family")).to_be_visible()
        expect(page.locator("html")).to_have_attribute("lang", language)
        set_theme(page, theme)

    open_family()
    expect(page.locator("#family-pending")).to_contain_text("3 children not exported yet")
    expect(page.locator("#family-changed")).to_contain_text("Has changes")
    expect(page.locator("#family-add")).to_be_visible()
    expect(page.locator("#family-export-open")).to_be_visible()
    expect(page.locator("#family-grid")).to_contain_text("Stopped")
    save_screen(page, folder, "workspace-variations-family", theme)
    save_screen(page, folder, "workspace-variations-family-wide", theme, width=1440)
    save_screen(page, folder, "workspace-variations-family-narrow", theme, width=390)
    axe_check(page, "the page of the family")

    # the screen of changes: one row, the numbers, and what each child changed against the exported version
    response = page.goto(f"{WORKSPACE}/changes?lang=en", wait_until="domcontentloaded")
    if response is None or not response.ok:
        raise RuntimeError("The screen of changes failed")
    expect(page.locator("main#changes-page")).to_be_visible()
    set_theme(page, theme)
    row = page.locator(f"#fam-{family}")
    expect(row).to_be_visible()
    expect(row.locator("td.lg-num").nth(0)).to_have_text("0")
    expect(row.locator("td.lg-num").nth(1)).to_have_text("2")
    expect(row.locator("td.lg-num").nth(2)).to_have_text("1")
    page.locator(f"#diff-open-{family} summary").click()
    expect(page.locator(f"#diff-{family}")).to_contain_text("(old title)", timeout=15000)
    expect(page.locator(f"#diff-{family}")).to_contain_text("is not in the history any more")
    expect(page.locator(f"#diff-{family}")).to_contain_text("Stopped after its last export")
    save_screen(page, folder, "workspace-variations-changes", theme)
    save_screen(page, folder, "workspace-variations-changes-wide", theme, width=1440)
    save_screen(page, folder, "workspace-variations-changes-narrow", theme, width=390)
    axe_check(page, "the screen of changes")

    # the dialog of the export from the screen: choose the set, the scope is "new or changed", the rows are grouped by set and say why
    page.set_viewport_size(VIEWPORT)
    row.locator("input[data-select-row]").check()
    page.click("#changes-export")
    expect(page.locator("#family-export-dialog")).to_be_visible()
    expect(page.locator("#fexport-scopes")).to_contain_text("Only new or changed children — 3 rows", timeout=15000)
    expect(page.locator("#fexport-rows")).to_contain_text("MUG-P-01")
    expect(page.locator("#fexport-go")).to_contain_text("Export 3 rows")
    expect(page.locator("#fexport-stopped, #fexport-operation")).to_have_count(0)
    save_screen(page, folder, "workspace-variations-export", theme)
    axe_check(page, "the export dialog")
    page.keyboard.press("Escape")
    expect(page.locator("#family-export-dialog")).to_be_hidden()

    # Vietnamese
    open_family("vi")
    expect(page.locator("#family-pending")).to_contain_text("3 child chưa xuất")
    expect(page.locator("#family-changed")).to_contain_text("Có thay đổi")
    expect(page.locator("#family-add")).to_contain_text("Thêm child")
    page.goto(f"{WORKSPACE}/changes?lang=vi", wait_until="domcontentloaded")
    expect(page.locator("main#changes-page h1")).to_have_text("Thay đổi chưa xuất")
    save_screen(page, folder, "workspace-variations-changes-vi", theme)
    if not drive:
        return

    # adding children in the three steps of the drawer
    open_family()
    page.click("#family-add")
    expect(page.locator("#family-add-drawer")).to_be_visible()
    expect(page.locator("#add-step-1")).to_be_visible(timeout=15000)
    save_screen(page, folder, "workspace-variations-add-1", theme)
    page.click("#add-next-1")
    expect(page.locator("#add-step-2")).to_be_visible(timeout=15000)
    page.select_option("#add-column", "color_name")
    page.fill("#add-pasted", "Pink\nRed\n\npink\nPurple")
    expect(page.locator("#add-counts-list")).to_contain_text("2 values can be added", timeout=15000)
    expect(page.locator("#add-counts-list")).to_contain_text("1 already a child of this set")
    expect(page.locator("#add-counts-list")).to_contain_text("1 repeated in the list")
    expect(page.locator("#add-counts-list")).to_contain_text("1 empty lines")
    page.fill("#add-title", "{base} - {color}")
    save_screen(page, folder, "workspace-variations-add-2", theme)
    page.click("#add-next-2")
    expect(page.locator("#add-step-3")).to_be_visible(timeout=15000)
    expect(page.locator("#add-preview-table tbody tr")).to_have_count(2)
    expect(page.locator("#add-preview-table")).to_contain_text("Plain mug - Pink")
    save_screen(page, folder, "workspace-variations-add-3", theme)
    axe_check(page, "the drawer of the children to add")
    page.click("#add-create")
    page.wait_for_url(re.compile(r"[?&]added=2"), timeout=20000)
    expect(page.locator("main#workspace-family")).to_be_visible()
    expect(page.locator("tr.lg-fam-row--new")).to_have_count(2)
    expect(page.locator("#family-pending")).to_contain_text("5 children not exported yet")
    save_screen(page, folder, "workspace-variations-family-added", theme)

    # the export of what changed: the file starts to download, a toast says how many rows and offers the file again
    response = page.goto(f"{WORKSPACE}/changes?lang=en", wait_until="domcontentloaded")
    expect(page.locator(f"#fam-{family}")).to_be_visible()
    page.locator(f"#fam-{family} input[data-select-row]").check()
    page.click("#changes-export")
    expect(page.locator("#fexport-scopes")).to_contain_text("Only new or changed children — 5 rows", timeout=15000)
    page.locator("#fexport-medium input[value='TXT']").check()
    # the children that were just added wait for the background audit (the gate holds a row nobody has checked): refresh until it has made them go
    for _ in range(30):
        if "Export 5 rows" in page.locator("#fexport-go").inner_text():
            break
        page.wait_for_timeout(1000)
        page.click("#fexport-refresh")
    expect(page.locator("#fexport-go")).to_contain_text("Export 5 rows", timeout=15000)
    with page.expect_download() as download:
        page.click("#fexport-go")
    if not download.value.suggested_filename.endswith(".txt"):
        raise RuntimeError("The export did not make a text file")
    expect(page.locator("#toast-region")).to_contain_text("Exported 5 rows.", timeout=15000)
    expect(page.locator("#toast-region a")).to_have_text("Download again")
    save_screen(page, folder, "workspace-variations-export-done", theme)
    # what is left: the stopped child waits (the template of this account has no column of the operation, so it cannot be sent as a delete row)
    page.goto(f"{WORKSPACE}/changes?lang=en", wait_until="domcontentloaded")
    row = page.locator(f"#fam-{family}")
    expect(row.locator("td.lg-num").nth(0)).to_have_text("0")
    expect(row.locator("td.lg-num").nth(1)).to_have_text("0")
    expect(row.locator("td.lg-num").nth(2)).to_have_text("1")


def inspect(page, manifest, folder, theme):
    import_screens(page, manifest, folder, theme)
    list_screen(page, folder, theme)
    detail_screen(page, manifest, folder, theme)
    editor_screen(page, manifest, folder, theme)
    clone_screen(page, manifest, folder, theme)
    compare_screen(page, manifest, folder, theme)
    history_screen(page, manifest, folder, theme)
    status_screen(page, manifest, folder, theme)
    conflict_screen(page, manifest, folder, theme)
    audit_screen(page, folder, theme)
    export_screen(page, manifest, folder, theme)
    etsy_copy_screen(page, manifest, folder, theme)


# ---------------------------------------------------------------------------------------------------------------------------------------- template requirements (ADR-071)


def template_requirements_owner_screens(page, manifest, folder, theme, drive):
    """An OWNER reads the tab "Yêu cầu của template" of each state of a template (ADR-071 §7). With drive (the last run) the drawer is driven and one column is marked by hand, so it is the last."""
    templates = manifest["templates"]

    def open_tab(key, language="en"):
        response = page.goto(f"{WORKSPACE}/templates/{templates[key]}/requirements?lang={language}", wait_until="domcontentloaded")
        if response is None or not response.ok:
            raise RuntimeError(f"The tab of the requirements failed: {key} ({None if response is None else response.status})")
        expect(page.locator("main#template-requirements")).to_be_visible()
        expect(page.locator("html")).to_have_attribute("lang", language)
        set_theme(page, theme)

    # read in full: the bar says so in a word, no warning
    open_tab("complete")
    expect(page.locator("#req-bar")).to_have_attribute("data-state", "complete")
    expect(page.locator("#req-bar")).to_contain_text("Read 8/8 columns")
    expect(page.locator("#req-bar")).to_contain_text("Complete")
    expect(page.locator("#req-partial")).to_have_count(0)
    expect(page.locator("#req-grid tbody tr")).to_have_count(8)
    expect(page.locator('#req-grid tr[data-column="item_type_keyword"]')).to_contain_text("Required")
    expect(page.locator('#req-grid tr[data-column="item_type_keyword"]')).to_contain_text("original word 'Required'")
    expect(page.locator('#req-grid tr[data-column="size_name"]')).to_contain_text("List in sheet Template")
    save_screen(page, folder, "tplreq-complete", theme)
    save_screen(page, folder, "tplreq-complete-wide", theme, width=1440)
    save_screen(page, folder, "tplreq-complete-narrow", theme, width=390)
    axe_check(page, "the tab of a template read in full")

    # read in part: the bar says "Partial", says why and lists what was not read
    open_tab("partial")
    expect(page.locator("#req-bar")).to_have_attribute("data-state", "partial")
    expect(page.locator("#req-bar")).to_contain_text("Partial")
    expect(page.locator("#req-partial")).to_be_visible()
    expect(page.locator("#req-unreadable")).to_contain_text("cannot be read: 1")
    expect(page.locator("#req-unmatched")).to_contain_text("Names in the definition sheet that match no column: 1")
    page.locator("#req-unmatched summary").click()
    expect(page.locator("#req-unmatched")).to_contain_text("search_term_extra")
    expect(page.locator('#req-grid tr[data-column="item_name"]')).to_contain_text("Unclear")
    save_screen(page, folder, "tplreq-partial", theme)
    save_screen(page, folder, "tplreq-partial-narrow", theme, width=390)
    axe_check(page, "the tab of a template read in part")

    # no definition sheet: the empty state explains and offers the one way, the mark by hand
    open_tab("empty")
    expect(page.locator("#req-nodefinition")).to_be_visible()
    expect(page.locator("#req-nodefinition")).to_contain_text("no definition sheet")
    expect(page.locator("#req-mark-first")).to_be_visible()
    expect(page.locator("#req-bar")).to_have_attribute("data-state", "partial")
    save_screen(page, folder, "tplreq-empty", theme)
    axe_check(page, "the tab of a template with no definition sheet")

    # the template of the family has no file: said, and its marks are in the table with their reasons
    open_tab("nofile")
    expect(page.locator("#req-nofile")).to_contain_text("no original Excel file")
    expect(page.locator('#req-grid tr[data-column="color_name"]')).to_contain_text("Marked by hand")
    expect(page.locator('#req-grid tr[data-column="color_name"]')).to_contain_text("A colour is needed for the set")
    save_screen(page, folder, "tplreq-nofile", theme)

    # a template that was never read: an invitation with the one button
    open_tab("never")
    expect(page.locator("#req-never")).to_be_visible()
    expect(page.locator("#req-read")).to_be_visible()
    save_screen(page, folder, "tplreq-never", theme)

    # a file that cannot be read: an alert with a sentence a person understands and a button to try again, no stack trace
    open_tab("failed")
    expect(page.locator("#req-failed")).to_have_attribute("role", "alert")
    expect(page.locator("#req-failed")).to_contain_text("could not be read")
    expect(page.locator("#req-retry")).to_be_visible()
    expect(page.locator("main")).not_to_contain_text("Exception")
    save_screen(page, folder, "tplreq-failed", theme)
    axe_check(page, "the tab of a file that cannot be read")

    # the same page in Vietnamese
    open_tab("complete", "vi")
    expect(page.locator("#req-bar")).to_contain_text("Đọc được 8/8 cột")
    expect(page.locator("#req-bar")).to_contain_text("Đủ")
    expect(page.locator("main")).not_to_contain_text("Required?")
    save_screen(page, folder, "tplreq-complete-vi", theme)
    if not drive:
        return

    # the filter keeps its state in the address and says so when no column has the level
    open_tab("complete")
    page.locator("#req-filters select[name=level]").select_option("REQUIRED")
    expect(page.locator("#req-grid tbody tr")).to_have_count(5)
    expect(page).to_have_url(re.compile(r"level=REQUIRED"))
    page.locator("#req-filters select[name=level]").select_option("UNCLEAR")
    expect(page.locator("#req-empty")).to_be_visible()
    expect(page.locator("#req-empty")).to_contain_text("No column has this level")
    page.locator("#req-filters select[name=level]").select_option("")
    expect(page.locator("#req-grid tbody tr")).to_have_count(8)

    # the drawer: Esc closes it and gives the focus back to the button that opened it
    opener = page.locator('#req-grid tr[data-column="color_name"] [data-req-edit]')
    opener.focus()
    page.keyboard.press("Enter")
    expect(page.locator("#req-drawer")).to_be_visible()
    expect(page.locator("#req-form [data-req-header]")).to_have_text("color_name")
    expect(page.locator("#req-form [data-req-file]")).to_contain_text("Preferred")
    page.keyboard.press("Escape")
    expect(page.locator("#req-drawer")).not_to_be_visible()
    expect(opener).to_be_focused()

    # a mark needs a reason: the browser refuses an empty one; with one, the column is marked and the notice counts the listings audited again
    opener.click()
    page.locator("#req-level").select_option("REQUIRED")
    page.locator("#req-reason").fill("Colour is needed in the title")
    save_screen(page, folder, "tplreq-drawer", theme)
    page.locator("#req-save").click()
    expect(page.locator("#notice")).to_contain_text("Column color_name was marked Required")
    expect(page.locator("#notice")).to_contain_text("listings will be audited again")
    row = page.locator('#req-grid tr[data-column="color_name"]')
    expect(row).to_have_attribute("data-source", "MANUAL")
    expect(row).to_contain_text("Colour is needed in the title")
    expect(page.locator("#req-manual")).to_have_text("1")
    expect(page.locator("#req-history-table")).to_contain_text("Marked by hand")
    save_screen(page, folder, "tplreq-marked", theme)


def template_requirements_seller_screens(page, manifest, folder, theme, drive):
    """A SELLER reads the tab with no button of a change, then works on the family and on the listing of its own (ADR-071 §7)."""
    templates = manifest["templates"]
    family = manifest["family"]
    response = page.goto(f"{WORKSPACE}/templates/{templates['complete']}/requirements?lang=en", wait_until="domcontentloaded")
    if response is None or not response.ok:
        raise RuntimeError("The tab of the requirements failed for a seller")
    expect(page.locator("main#template-requirements")).to_be_visible()
    set_theme(page, theme)
    expect(page.locator("[data-req-edit]")).to_have_count(0)
    expect(page.locator("#req-refresh")).to_have_count(0)
    expect(page.locator("#req-drawer")).to_have_count(0)
    save_screen(page, folder, "tplreq-readonly", theme)

    # the grid of the family
    response = page.goto(f"{WORKSPACE}/families/{family}?lang=en", wait_until="domcontentloaded")
    if response is None or not response.ok:
        raise RuntimeError("The page of the family failed")
    expect(page.locator("main#workspace-family")).to_be_visible()
    set_theme(page, theme)
    header = page.locator('#family-grid thead th[data-key="color_name"] .lg-fam-req')
    expect(header).to_be_visible()
    expect(header).to_have_attribute("title", re.compile(r"Marked by hand by .*: A colour is needed for the set"))
    expect(page.locator('#family-grid thead th[data-key="item_name"] .lg-fam-req')).to_be_visible()
    expect(page.locator('#family-grid thead th[data-key="item_sku"] .lg-fam-req')).to_have_count(0)
    third, fourth = manifest["children"][2], manifest["children"][3]
    # the empty required cell and the value outside the list are marked as errors, in a word and a shape
    expect(page.locator(f"#row-{third} td.lg-fam-cell--severe")).to_have_count(1)
    expect(page.locator(f"#row-{fourth} td.lg-fam-cell--severe")).to_have_count(1)
    expect(page.locator(f"#row-{third} td.lg-fam-cell--severe .lg-fam-mark")).to_be_visible()
    # the summary has a group "Template" with the number of cells missing, by column
    expect(page.locator("#family-template-table")).to_contain_text("Missing color_name in 1 child(ren)")
    expect(page.locator("#family-template-table")).to_contain_text("Value outside the list in size_name, in 1 child(ren)")
    expect(page.locator("#family-rules-template")).to_have_text("Template")
    # a column with a list is an input with a choice
    expect(page.locator("datalist[id^=dl-]").first).to_be_attached()
    first_color = page.locator(f'input[name="v.{manifest["children"][0]}.color_name"]')
    expect(first_color).to_have_attribute("list", re.compile(r"dl-\d+"))
    save_screen(page, folder, "tplreq-grid", theme)
    save_screen(page, folder, "tplreq-grid-wide", theme, width=1440)
    save_screen(page, folder, "tplreq-grid-narrow", theme, width=390)
    axe_check(page, "the grid of the family with its requirements")

    # the filter shows only the rows that miss a required column
    page.locator("#family-missing-only").click()
    expect(page.locator(f"#row-{third}")).to_be_visible()
    expect(page.locator(f"#row-{manifest['children'][0]}")).to_be_hidden()
    expect(page.locator("#family-missing-only")).to_have_attribute("aria-pressed", "true")
    save_screen(page, folder, "tplreq-grid-filtered", theme)
    page.locator("#family-missing-only").click()
    expect(page.locator(f"#row-{manifest['children'][0]}")).to_be_visible()

    if drive:
        # a pasted value that is not in the list is said at once; a value in the list is not; nothing is saved
        box = page.locator(f'input[name="v.{manifest["children"][0]}.color_name"]')
        box.fill("Purple")
        box.blur()
        expect(box).to_have_attribute("aria-invalid", "true")
        note = page.locator(f'#row-{manifest["children"][0]} .lg-fam-invalid')
        expect(note).to_be_visible()
        expect(note).to_contain_text("This value is not in the template's list")
        save_screen(page, folder, "tplreq-grid-invalid", theme)
        box.fill("Green")
        box.blur()
        expect(note).to_have_count(0)
        expect(box).not_to_have_attribute("aria-invalid", "true")
        # the test of unsaved text marks the cell as the audit does
        box.fill("")
        page.locator("#family-check").click()
        expect(page.locator(f"#row-{manifest['children'][0]} td.lg-fam-cell--severe")).to_have_count(1, timeout=20000)

    # the listing of its own
    response = page.goto(f"{WORKSPACE}/listings/{manifest['solo']}?lang=en", wait_until="domcontentloaded")
    if response is None or not response.ok:
        raise RuntimeError("The page of the listing failed")
    expect(page.locator("main")).to_be_visible()
    set_theme(page, theme)
    expect(page.locator("#listing-form .lg-fam-req").first).to_be_visible()
    expect(page.locator("#findings-panel .lg-fpanel__section")).to_have_text("Template")
    expect(page.locator("#findings-panel")).to_contain_text("is empty: the template requires it")
    expect(page.locator("#findings-panel")).to_contain_text("is not in the template's list of valid values")
    expect(page.locator("#findings-panel")).to_contain_text("Marked by hand by")
    expect(page.locator("#edit-passthrough")).to_have_count(0)
    save_screen(page, folder, "tplreq-listing", theme)
    save_screen(page, folder, "tplreq-listing-narrow", theme, width=390)
    axe_check(page, "the page of a listing with its requirements")


def queue_screens(owner, seller, manifest, folder):
    """The work queue and the bulk fix (ADR-073), the whole demo flow. Both themes are taken at each stage before the stage is driven."""
    family = manifest["family"]
    alpha = manifest["alpha"]
    mark = manifest["mark"]
    queue_path = f"{WORKSPACE}/queue"
    alpha_queue = f"{queue_path}?project={alpha}&scope=all"

    def go(page, address, main):
        response = page.goto(address + ("&" if "?" in address else "?") + "lang=vi", wait_until="load")
        if response is None or not response.ok:
            raise RuntimeError(f"Queue page failed ({None if response is None else response.status}): {address}")
        expect(page.locator(main)).to_be_visible()
        expect(page.locator("html")).to_have_attribute("lang", "vi")

    def no_sideways_scroll(page, name):
        for width in (1440, 1280, 1024, 390):
            page.set_viewport_size({"width": width, "height": 844})
            overflow = page.evaluate("document.documentElement.scrollWidth - window.innerWidth")
            page.set_viewport_size(VIEWPORT)
            if overflow > 1:
                raise RuntimeError(f"{name} scrolls sideways by {overflow}px at {width}")

    def take(page, name, narrow=False, max_height=2200):
        """The page as it is now, in both themes; nothing is loaded again, so what was opened stays open."""
        for theme in ("light", "dark"):
            set_theme(page, theme)
            save_screen(page, folder, f"workspace-queue-{name}", theme, max_height=max_height, width=1440)
            axe_check(page, f"queue {name} {theme}")
            if narrow:
                save_screen(page, folder, f"workspace-queue-{name}-narrow", theme, max_height=3200, width=390)
        set_theme(page, "light")
        no_sideways_scroll(page, name)

    def take_open(page, name):
        """A dialog or a drawer that is open, in both themes."""
        for theme in ("light", "dark"):
            set_theme_open(page, theme)
            save_screen(page, folder, f"workspace-queue-{name}", theme, max_height=1000, width=1440)
            axe_check(page, f"queue {name} {theme}")
        set_theme_open(page, "light")

    # nothing to do in the second project
    go(owner, f"{queue_path}?project={manifest['beta']}", "main#workspace-queue")
    expect(owner.locator("#queue-empty")).to_be_visible()
    take(owner, "empty", narrow=True)

    # the new mark of the project's watchlist: how many listings it would flag, before it is saved
    go(owner, f"/console/watchlist?project={alpha}&add=1", "main#watchlist-page")
    owner.locator("#mark").fill(mark)
    owner.locator("#watch-impact-open").click()
    expect(owner.locator("#watch-impact #change-impact")).to_be_visible()
    expect(owner.locator("#change-impact")).to_contain_text(mark)
    take(owner, "watch-impact")
    owner.locator("#save-form button[type=submit]").click()
    expect(owner.locator("#notice")).to_be_visible()

    # the audit waits for the marker: the queue says what is being audited again and why
    go(owner, alpha_queue, "main#workspace-queue")
    expect(owner.locator("#queue-progress")).to_be_visible(timeout=20000)
    take(owner, "auditing")
    Path(manifest["go"]).write_text("go", encoding="utf-8")
    # the banner asks every few seconds and reads the page again once nothing runs
    expect(owner.locator("#queue-progress")).to_have_count(0, timeout=90000)
    group = owner.locator("#queue-list article[data-kind='MARK']", has_text=mark)
    expect(group).to_have_count(1)
    # an OWNER is responsible for no set: the count of the menu stays hidden, not an empty mark
    expect(owner.locator("[data-queue-badge$='/queue/badge']")).to_be_hidden()
    group.locator("details.lg-queue__why").evaluate("element => element.open = true")
    take(owner, "work", narrow=True)

    # what changing it would touch, and why it is there
    group.get_by_role("button", name="Xem tác động").click()
    expect(owner.locator("#queue-impact")).to_be_visible()
    take(owner, "impact")
    opener = group.locator("a[data-dialog-open='evidence-drawer']")
    opener.click()
    expect(owner.locator("#evidence-body [data-evidence='watchlist']")).to_be_visible()
    take_open(owner, "evidence")
    owner.keyboard.press("Escape")
    expect(owner.locator("#evidence-drawer")).to_be_hidden()
    expect(opener).to_be_focused()

    # the sets of a group, and giving them to a person: the box asks first, Esc closes it and the button has the focus again
    group.get_by_role("button", name="Mở từng bộ").click()
    sets = group.locator(".lg-queue__sets")
    expect(sets).to_contain_text("MUG-P")
    take(owner, "sets", narrow=True)
    assign = sets.locator("button[data-assign-open]")
    assign.click()
    expect(owner.locator("dialog[id^='assign-dialog-']")).to_be_visible()
    take_open(owner, "assign")
    owner.keyboard.press("Escape")
    expect(owner.locator("dialog[id^='assign-dialog-']")).to_be_hidden()
    expect(assign).to_be_focused()

    def fix(shots):
        go(owner, alpha_queue, "main#workspace-queue")
        card = owner.locator("#queue-list article[data-kind='MARK']", has_text=mark)
        expect(card).to_have_count(1, timeout=60000)
        card.get_by_role("link", name="Sửa hàng loạt").click()
        expect(owner.locator("main#workspace-bulk #bulk-form")).to_be_visible()
        owner.locator("input[name=operation][value=DELETE]").check()
        expect(owner.locator("#bulk-replacement")).to_be_hidden()
        owner.locator("input[name=operation][value=REPLACE]").check()
        expect(owner.locator("#bulk-replacement")).to_be_visible()
        expect(owner.locator("#bulk-find")).to_have_value(mark)
        owner.locator("#bulk-replacement").fill("Plain")
        if shots:
            take(owner, "bulk-choose", narrow=True)
        owner.locator("#bulk-preview").click()
        expect(owner.locator("#bulk-apply-open")).to_be_visible(timeout=60000)
        expect(owner.locator("#bulk-apply-open")).to_have_text("Áp dụng cho 4 child ở 1 bộ")
        if shots:
            take(owner, "preview", narrow=True, max_height=3200)
            # a row taken out: the button says the new number, and taking it back restores it
            box = owner.locator("#bulk-select input[name=keep]").first
            box.uncheck()
            expect(owner.locator("#bulk-apply-open")).to_have_text("Áp dụng cho 3 child ở 1 bộ")
            box.check()
            expect(owner.locator("#bulk-apply-open")).to_have_text("Áp dụng cho 4 child ở 1 bộ")
        owner.locator("#bulk-apply-open").click()
        expect(owner.locator("#bulk-apply-dialog")).to_be_visible()
        if shots:
            take_open(owner, "apply-confirm")
        owner.locator("#bulk-apply-confirm").click()
        expect(owner.locator("main#workspace-bulk-run #bulk-run-rows")).to_be_visible(timeout=60000)
        return owner.url.split("?")[0]

    # apply, undo the whole run, and apply again
    first = fix(shots=True)
    take(owner, "run", narrow=True)
    owner.locator("#bulk-undo-open").click()
    expect(owner.locator("#bulk-undo-dialog")).to_be_visible()
    owner.locator("#bulk-undo-confirm").click()
    expect(owner.locator("#bulk-run-undone")).to_be_visible(timeout=60000)
    take(owner, "run-undone")
    second = fix(shots=False)
    if first == second:
        raise RuntimeError("The second fix has to be a run of its own")

    # the seller lands on the queue, sends the fixed set to review; the owner approves it
    response = seller.goto("/console/?lang=vi", wait_until="load")
    if response is None or not response.ok or "/console/workspace/queue" not in seller.url:
        raise RuntimeError(f"The seller did not land on the queue: {seller.url}")
    expect(seller.locator("[data-queue-badge$='/queue/badge']")).to_have_text(re.compile(r"^[0-9]+ nhóm$"))
    take(seller, "seller", narrow=True)
    # the audit of the rows that were written is made by the test every second; the gate reads it. A queue whose audit just ended reads itself again, so the next page
    # is asked for once that is over
    expect(seller.locator("#queue-progress")).to_have_count(0, timeout=90000)
    time.sleep(4)
    seller.wait_for_load_state("load")
    go(seller, f"{WORKSPACE}/families/{family}", "main#workspace-family")
    seller.locator("#family-review #review-send").click()
    expect(seller.locator("#review-withdraw")).to_be_visible()
    go(owner, f"{WORKSPACE}/review/{family}", "main#review-set")
    owner.keyboard.press("a")
    expect(owner.locator("#review-approve-dialog")).to_be_visible()
    owner.locator("#review-approve-confirm").click()
    expect(owner.locator("#notice")).to_be_visible()

    # the page of the run now offers the export of what changed
    go(owner, second, "main#workspace-bulk-run")
    expect(owner.locator("#bulk-run-exports a")).to_have_count(1)
    take(owner, "run-export")
    owner.locator("#bulk-run-exports a").click()
    expect(owner.locator("main#family-export-page")).to_be_visible()
    owner.locator("#fexport-medium input[value='TXT']").check()
    expect(owner.locator("#fexport-go")).to_be_enabled(timeout=15000)
    with owner.expect_download() as download:
        owner.locator("#fexport-go").click()
    if not download.value.suggested_filename.endswith(".txt"):
        raise RuntimeError("The export of what changed did not make a text file")

    # the queue after it all: the group of the mark is gone
    go(owner, alpha_queue, "main#workspace-queue")
    expect(owner.locator("#queue-list article[data-kind='MARK']", has_text=mark)).to_have_count(0, timeout=60000)


def board_screens(owner, seller, manifest, folder):
    """The boards (ADR-074): the portfolio of every project and the board of one, the period kept in the address, a number that opens its list, the report on screen and as
    it prints on A4, the empty board of a project with no account, the sentence when an answer does not come, and a seller who gets nothing. Both themes and 390 px."""
    alpha = manifest["alpha"]
    beta = manifest["beta"]
    boards = f"{WORKSPACE}/dashboard"

    def go(page, address, main="main#workspace-board"):
        response = page.goto(address + ("&" if "?" in address else "?") + "lang=vi", wait_until="load")
        if response is None or not response.ok:
            raise RuntimeError(f"Board page failed ({None if response is None else response.status}): {address}")
        expect(page.locator(main)).to_be_visible()
        expect(page.locator("html")).to_have_attribute("lang", "vi")

    def no_sideways_scroll(page, name):
        for width in (1440, 1280, 1024, 390):
            page.set_viewport_size({"width": width, "height": 844})
            overflow = page.evaluate("document.documentElement.scrollWidth - window.innerWidth")
            page.set_viewport_size(VIEWPORT)
            if overflow > 1:
                raise RuntimeError(f"{name} scrolls sideways by {overflow}px at {width}")

    def take(page, name, narrow=False):
        for theme in ("light", "dark"):
            set_theme(page, theme)
            save_screen(page, folder, f"workspace-dashboard-{name}", theme, max_height=4200, width=1440)
            axe_check(page, f"dashboard {name} {theme}")
            if narrow:
                save_screen(page, folder, f"workspace-dashboard-{name}-narrow", theme, max_height=6000, width=390)
                page.set_viewport_size({"width": 390, "height": 844})
                axe_check(page, f"dashboard {name} narrow {theme}")
                page.set_viewport_size(VIEWPORT)
        set_theme(page, "light")
        no_sideways_scroll(page, name)

    # the counts are made by the application's own thread: the board is read again until nothing is said to be missing and the set that waits is there
    for _ in range(60):
        go(owner, boards + "?project=all&days=30")
        sent = owner.locator(f"#project-{alpha} [data-figure='sent'] .lg-figures__value")
        if owner.locator("#board-partial").count() == 0 and sent.count() == 1 and sent.inner_text() != "0":
            break
        owner.wait_for_timeout(1000)
    expect(owner.locator("#board-partial")).to_have_count(0)
    expect(owner.locator("#board-request-failed")).to_be_hidden()
    expect(owner.locator(f"#project-{alpha} [data-figure='sent'] .lg-figures__value")).not_to_have_text("0")
    expect(owner.locator("#board-updated")).to_contain_text("Cập nhật lúc")
    expect(owner.locator(f"#project-{beta}")).to_contain_text("Chưa có lead")
    take(owner, "portfolio", narrow=True)

    # the period stays in the address; htmx swaps the board and the focus stays on the period that was chosen
    go(owner, boards + "?project=all&days=30")
    owner.locator("#board-period a", has_text="7 ngày").focus()
    owner.keyboard.press("Enter")
    expect(owner).to_have_url(re.compile(r"days=7"))
    expect(owner.locator("#board-period a[aria-current='page']")).to_contain_text("7 ngày")
    expect(owner.locator("#board-period a[aria-current='page']")).to_be_focused()

    # a chart's numbers are a table a person opens with the keys
    owner.locator("#board-chart-review summary").focus()
    owner.keyboard.press("Enter")
    expect(owner.locator("#board-chart-review-table")).to_be_visible()

    # an answer that does not come is said, with a way to try again, and the board stays
    owner.route(re.compile(r".*/console/workspace/dashboard\?project=all&days=90.*"), lambda route: route.abort())
    owner.locator("#board-period a", has_text="90 ngày").click()
    expect(owner.locator("#board-request-failed")).to_be_visible()
    expect(owner.locator("#board-stuck")).to_be_visible()
    for theme in ("light", "dark"):
        set_theme_open(owner, theme)
        save_screen(owner, folder, "workspace-dashboard-failed", theme, max_height=900, width=1440)
        axe_check(owner, f"dashboard failed {theme}")
    owner.unroute_all()

    # a number opens its list, filtered the same way
    go(owner, boards + "?project=all&days=30")
    owner.locator(f"#project-{alpha} [data-figure='waiting'] a").click()
    expect(owner).to_have_url(re.compile(r"/console/workspace/review\?project=" + alpha))

    go(owner, boards + f"?project={alpha}&days=30")
    expect(owner.locator("#board-sellers")).to_be_visible()
    take(owner, "project", narrow=True)

    go(owner, boards + f"?project={beta}&days=30")
    expect(owner.locator("#board-empty")).to_be_visible()
    take(owner, "empty")

    go(owner, boards + "/report?project=all&days=30", "main#workspace-board-report")
    expect(owner.locator("#report-print")).to_be_visible()
    take(owner, "report")
    owner.emulate_media(media="print")
    expect(owner.locator("#report-print")).to_be_hidden()
    expect(owner.locator(".app-side")).to_be_hidden()
    if folder is not None:
        # A4 at 96 dots an inch, inside the 12 mm margins of the page
        owner.set_viewport_size({"width": 703, "height": 1032})
        owner.screenshot(path=folder / "workspace-dashboard-print-light.png", full_page=True, animations="disabled", scale="css")
        optimize_png(folder / "workspace-dashboard-print-light.png")
        pdf = owner.pdf(prefer_css_page_size=True, print_background=False)
        pages = len(re.findall(rb"/Type\s*/Page(?![a-zA-Z])", pdf))
        print(f"report: {pages} page(s) on A4")
        owner.set_viewport_size(VIEWPORT)
    owner.emulate_media(media="screen")

    response = owner.goto(boards + "?project=all&lang=en", wait_until="load")
    if response is None or not response.ok:
        raise RuntimeError("The English board failed")
    expect(owner.locator("h1")).to_contain_text("Portfolio dashboard")
    save_screen(owner, folder, "workspace-dashboard-portfolio-en", "light", max_height=1400, width=1440)
    owner.goto(boards + "?project=all&lang=vi", wait_until="load")

    response = seller.goto(boards + "?lang=vi", wait_until="load")
    if response is None or response.status != 404:
        raise RuntimeError(f"A seller got {None if response is None else response.status} for the dashboard")


def set_theme_open(page, theme):
    """The theme of a page with a dialog open: the picker of the theme is behind the dialog, so the attribute it sets is set."""
    page.evaluate("theme => document.documentElement.setAttribute('data-console-theme', theme)", theme)
    expect(page.locator("html")).to_have_attribute("data-console-theme", theme)


def main():
    if len(sys.argv) != 2:
        raise SystemExit("usage: capture-workspace-screens.py <manifest.json>")
    manifest = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
    origin = os.environ["LG_WORKSPACE_URL"].rstrip("/")
    address = urlsplit(origin)
    if address.scheme != "http" or address.hostname not in {"localhost", "127.0.0.1"} or address.netloc != f"{address.hostname}:{address.port}":
        raise SystemExit("Workspace screenshots require a local test server.")
    dest = os.environ.get("LG_WORKSPACE_SCREENSHOTS")
    with sync_playwright() as playwright, TemporaryDirectory(prefix="lg-workspace-screens-") as temp:
        browser = playwright.chromium.launch(executable_path=os.environ.get("LG_CHROMIUM_PATH"))
        with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US",
                                 service_workers="block") as context:
            # The test assertion can only be sent to the local Spring test server.
            context.route("**/*", lambda route: route.continue_(headers={
                **route.request.headers, "Cf-Access-Jwt-Assertion": os.environ["LG_WORKSPACE_TEST_ASSERTION"]
            }) if route.request.url.startswith(origin + "/") else route.abort())
            page = context.new_page()
            staged = Path(temp) if dest else None
            if manifest.get("components"):
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_TEST_ASSERTION"]))
                    guide = signed.new_page()
                    for language in ("en", "vi"):
                        for theme in ("light", "dark"):
                            components_screens(guide, staged, theme, language, interact=(theme == "light"))
            elif manifest.get("listingPage"):
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_MEMBER_ASSERTION"]))
                    for theme in ("light", "dark"):
                        listing_page_screens(signed.new_page(), manifest, staged, theme, drive=(theme == "light"))
            elif manifest.get("families"):
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_MEMBER_ASSERTION"]))
                    # the driven run saves, so it is the last: the other theme sees the family as the seller found it
                    for theme in ("dark", "light"):
                        families_screens(signed.new_page(), manifest, staged, theme, drive=(theme == "light"))
            elif manifest.get("templateRequirements"):
                # the owner reads and marks (the driven run, light, is the last: it changes the template), the seller reads the page, the grid and the listing
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_MEMBER_ASSERTION"]))
                    for theme in ("dark", "light"):
                        template_requirements_seller_screens(signed.new_page(), manifest, staged, theme, drive=(theme == "light"))
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_TEST_ASSERTION"]))
                    for theme in ("dark", "light"):
                        template_requirements_owner_screens(signed.new_page(), manifest, staged, theme, drive=(theme == "light"))
            elif manifest.get("boards"):
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="vi-VN", service_workers="block") as lead, \
                        browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="vi-VN", service_workers="block") as signed:
                    lead.route("**/*", signing(origin, os.environ["LG_WORKSPACE_TEST_ASSERTION"]))
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_MEMBER_ASSERTION"]))
                    board_screens(lead.new_page(), signed.new_page(), manifest, staged)
            elif manifest.get("queue"):
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="vi-VN", service_workers="block", accept_downloads=True) as lead, \
                        browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="vi-VN", service_workers="block") as signed:
                    lead.route("**/*", signing(origin, os.environ["LG_WORKSPACE_TEST_ASSERTION"]))
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_MEMBER_ASSERTION"]))
                    queue_screens(lead.new_page(), signed.new_page(), manifest, staged)
            elif manifest.get("review"):
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="vi-VN", service_workers="block") as reviewer, \
                        browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="vi-VN", service_workers="block") as signed:
                    reviewer.route("**/*", signing(origin, os.environ["LG_WORKSPACE_TEST_ASSERTION"]))
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_MEMBER_ASSERTION"]))
                    review_screens(reviewer.new_page(), signed.new_page(), manifest, staged)
            elif manifest.get("variations"):
                # the owner writes the patterns, the seller reads the page and the screens; the driven run (light) adds children and exports, so it is the last
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_TEST_ASSERTION"]))
                    for theme in ("light", "dark"):
                        variations_owner_screens(signed.new_page(), manifest, staged, theme, drive=(theme == "light"))
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block", accept_downloads=True) as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_MEMBER_ASSERTION"]))
                    for theme in ("dark", "light"):
                        variations_seller_screens(signed.new_page(), manifest, staged, theme, drive=(theme == "light"))
            elif manifest.get("variationsBefore"):
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_MEMBER_ASSERTION"]))
                    for theme in ("light", "dark"):
                        variations_before_screens(signed.new_page(), manifest, staged, theme)
            elif manifest.get("familiesBefore"):
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_MEMBER_ASSERTION"]))
                    for theme in ("light", "dark"):
                        families_before_screens(signed.new_page(), manifest, staged, theme)
            elif manifest.get("listingPageBefore"):
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_MEMBER_ASSERTION"]))
                    for theme in ("light", "dark"):
                        listing_page_before_screens(signed.new_page(), manifest, staged, theme)
            elif manifest.get("ruleProfile"):
                for role, assertion in (("owner", os.environ["LG_WORKSPACE_TEST_ASSERTION"]), ("seller", os.environ["LG_WORKSPACE_MEMBER_ASSERTION"])):
                    with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                        signed.route("**/*", signing(origin, assertion))
                        for theme in ("light", "dark"):
                            rule_profile_screens(signed.new_page(), manifest, role, staged, theme)
            elif manifest.get("ruleProfileBefore"):
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_TEST_ASSERTION"]))
                    for theme in ("light", "dark"):
                        rule_profile_before_screens(signed.new_page(), manifest, staged, theme)
            elif manifest.get("projectsBefore"):
                with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                    signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_TEST_ASSERTION"]))
                    for theme in ("light", "dark"):
                        before_screens(signed.new_page(), staged, theme)
            elif manifest.get("projects"):
                for role, assertion in (("owner", os.environ["LG_WORKSPACE_TEST_ASSERTION"]), ("seller", os.environ["LG_WORKSPACE_MEMBER_ASSERTION"])):
                    with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                        signed.route("**/*", signing(origin, assertion))
                        for theme in ("light", "dark"):
                            project_screens(signed.new_page(), manifest, role, staged, theme)
            elif manifest.get("logo"):
                problems = []
                for scheme in ("light", "dark"):
                    with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block",
                                             color_scheme=scheme) as visitor:
                        visitor.route("**/*", lambda route: route.continue_() if route.request.url.startswith(origin + "/") else route.abort())
                        logo_checks(visitor.new_page(), scheme, False, problems)
                    with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block",
                                             color_scheme=scheme) as signed:
                        signed.route("**/*", signing(origin, os.environ["LG_WORKSPACE_TEST_ASSERTION"]))
                        logo_checks(signed.new_page(), scheme, True, problems)
                if problems:
                    raise SystemExit("The lockup is not shown once in the file of the theme in force:\n" + "\n".join(problems))
            elif manifest.get("menu"):
                for role, assertion in (("admin", os.environ["LG_WORKSPACE_TEST_ASSERTION"]), ("member", os.environ["LG_WORKSPACE_MEMBER_ASSERTION"])):
                    with browser.new_context(base_url=origin, viewport=VIEWPORT, device_scale_factor=1, locale="en-US", service_workers="block") as signed:
                        signed.route("**/*", signing(origin, assertion))
                        for theme in ("light", "dark"):
                            menu_screens(signed.new_page(), manifest, role, staged, theme)
            else:
                for theme in ("light", "dark"):
                    inspect(page, manifest, staged, theme)
            if staged:
                output = Path(dest)
                output.mkdir(parents=True, exist_ok=True)
                for file in sorted(staged.glob("*.png")):
                    (output / file.name).write_bytes(file.read_bytes())
        browser.close()
    if manifest.get("components"):
        print("Passed: the style guide of the component library in English and Vietnamese, in both themes, with its parts driven.")
    elif manifest.get("listingPage"):
        print("Passed: the unified listing page: the findings, the test of unsaved text, the scroll to a finding, Ctrl+S, a verdict, the next listing, Vietnamese and a narrow window, in both themes.")
    elif manifest.get("families"):
        print("Passed: the list by family opened, the grid of a family with a template of text, a marked cell, the summary by rule, the drawer, the copy of a cell, Ctrl+S, Vietnamese and a narrow window, in both themes.")
    elif manifest.get("boards"):
        print("Passed: the portfolio and a project board, the period in the address, a number that opens its list, the failed request, the empty board, the report on screen and on A4, in both themes and at 390 px.")
    elif manifest.get("queue"):
        print("Passed: the work queue empty, auditing and with work, what a watchlist mark and a group would touch, the evidence drawer, a bulk fix in three steps, its undo, the fix again, the review and the export of what changed, in both themes and at 390 px.")
    elif manifest.get("review"):
        print("Passed: the queue empty and with a set, the page of the set with its differences and keys, a comment from a cell, the set sent back, approved, changed again and held back by the export, in both themes and at 390 px.")
    elif manifest.get("variations"):
        print("Passed: the SKU patterns with their problems and next SKUs, the family that was posted, the screen of changes with the difference against the exported version, the export dialog, "
              "the three steps of adding children and the export of what changed, in both themes, in Vietnamese and at 390 px.")
    elif manifest.get("variationsBefore"):
        print("Passed: the page of a posted family with the variations off, in both themes.")
    elif manifest.get("familiesBefore"):
        print("Passed: the list and the page of a parent with the families off, in both themes.")
    elif manifest.get("listingPageBefore"):
        print("Passed: the detail page and the editor of a listing with the unified page off, in both themes.")
    elif manifest.get("ruleProfile"):
        print("Passed: the rule profile page, a changed level, the allowlist and the listing page with the source of each finding, in both themes.")
    elif manifest.get("ruleProfileBefore"):
        print("Passed: the listing page with the rule profiles off, in both themes.")
    elif manifest.get("projectsBefore"):
        print("Passed: the list and the accounts page with the projects off, in both themes.")
    elif manifest.get("projects"):
        print("Passed: the project picker, the projects, their settings, people and brands for an owner and a seller in both themes.")
    elif manifest.get("logo"):
        print("Passed: one lockup, in the file of the theme in force, on the sign-in page, the page of a sign-in link and the sidebar, with a light and a dark system and each "
              "choice of the theme picker, and the cobalt one on paper.")
    elif manifest.get("menu"):
        print(f"Passed: the {manifest['mode']} console menu for an administrator and a member in both themes.")
    else:
        print("Passed: import, list, detail, editor, clone, compare, history, status, conflict, audit, export and Etsy copy pages in both themes.")


if __name__ == "__main__":
    main()
