"""Page-level checks, performance measurements and baseline rendering."""

import html
import json
import re
from collections import Counter


PRIMARY = 'main .lg-btn--primary, main [data-primary="true"]'
AXE = """tags => axe.run(document, {runOnly: tags})
    .then(result => result.violations.map(({id, impact, help, nodes}) =>
        ({id, impact, help, nodes: nodes.map(node => node.target)})))"""
WCAG_TAGS = ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa"]


def measure_viewport(page, viewport, measure):
    page.set_viewport_size(viewport)
    page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
    return page.evaluate(measure)


def axe_violations(page, axe, best_practice=False):
    if not page.evaluate("() => !!window.axe"):
        page.evaluate(axe)
    tags = WCAG_TAGS + ["best-practice"] if best_practice else WCAG_TAGS
    return page.evaluate(AXE, tags)


def capture(page, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    page.screenshot(path=str(path), full_page=True, animations="disabled", scale="css")

SCENARIOS = {
    "seller": "Nhập XLSM, sửa việc ưu tiên, gửi duyệt và xuất",
    "reviewer": "Mở bộ chờ duyệt, góp ý một ô và duyệt",
    "lead": "Xem tình hình project, sửa hàng loạt và hoàn tác",
    "owner": "Xem rủi ro bốn project và mở cảnh báo",
    # the sign-in journeys of UX-7 (signin.py)
    "return": "Mở một trang cần đăng nhập, đăng nhập bằng link qua email và về đúng trang đó",
    "used-link": "Mở lại một link đã dùng và xin link mới",
    "first": "Đăng nhập từ trang đăng nhập khi chưa có project dùng gần nhất, tới trang làm việc",
    "nojs": "Hành trình đầu khi trình duyệt tắt JavaScript",
}
INPUT_NAMES = {"mouse": "Chuột", "keyboard": "Bàn phím"}

ISSUE_NAMES = {
    "journey-blocked": "Hành trình bị chặn",
    "h1": "Số tiêu đề h1 khác 1",
    "no-primary": "Thiếu nút chính",
    "multiple-primary": "Nhiều nút chính",
    "disabled-no-reason": "Điều khiển bị vô hiệu hóa thiếu lý do",
    "empty-no-action": "Trạng thái trống thiếu hành động",
    "error-no-recovery": "Thông báo lỗi thiếu cách khắc phục",
    "color-only": "Trạng thái có thể chỉ phân biệt bằng màu",
    "vi-copy": "Chữ tiếng Anh hoặc khóa dịch còn sót",
    "overflow": "Cuộn ngang toàn trang",
    "many-tabs": "Hành trình cần nhiều lần Tab",
    "dead-end": "Trang không có lối đi tiếp",
    "axe:document-title": "Thiếu tiêu đề tài liệu",
    "axe:html-has-lang": "Thiếu thuộc tính ngôn ngữ",
    "axe:color-contrast": "Độ tương phản chữ thấp",
    "axe:label": "Trường nhập thiếu nhãn",
    "axe:button-name": "Nút thiếu tên truy cập",
    "axe:scrollable-region-focusable": "Vùng cuộn thiếu điểm dừng bàn phím",
    "axe:aria-allowed-role": "Vai trò ARIA dùng sai phần tử",
    "axe:link-name": "Liên kết thiếu tên truy cập",
}


def issue_name(issue):
    return ISSUE_NAMES.get(issue["code"], issue["code"])


# Observe actionability without clicking, scrolling, or artificially moving focus.
PERF_INIT = """(() => {
    window.uxLcp = null;
    window.uxActionable = null;
    new PerformanceObserver(list => {
        window.uxLcp = list.getEntries().at(-1).startTime;
    }).observe({type: 'largest-contentful-paint', buffered: true});
    function frame() {
        const targets = document.querySelectorAll(
            'main .lg-btn--primary, main [data-primary="true"], main a[href], main button');
        for (const el of targets) {
            if (el.matches(':disabled,[aria-disabled="true"]') || el.closest('[inert]')) continue;
            const r = el.getBoundingClientRect();
            const hit = document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2);
            if (hit && el.contains(hit)) {
                window.uxActionable = performance.now();
                return;
            }
        }
        requestAnimationFrame(frame);
    }
    requestAnimationFrame(frame);
})()"""

PERF_READ = """() => {
    const resources = performance.getEntriesByType('resource');
    const bytes = pattern => resources.filter(r => pattern.test(new URL(r.name).pathname))
        .reduce((total, r) => total + r.encodedBodySize, 0);
    return {jsBytes: bytes(/\\.m?js$/i), cssBytes: bytes(/\\.css$/i),
        lcpMs: window.uxLcp, actionableMs: window.uxActionable};
}"""

HEURISTICS = r"""({primary, messages}) => {
    const shown = el => el.getClientRects().length && getComputedStyle(el).visibility !== 'hidden';
    const text = el => (el.innerText || '').trim();
    const find = selector => [...document.querySelectorAll(selector)].filter(shown);
    const target = el => el.id ? '#' + CSS.escape(el.id) : el.tagName.toLowerCase() +
        [...el.classList].slice(0, 2).map(c => '.' + CSS.escape(c)).join('');
    const findings = [];
    const add = (code, level, detail, el) => findings.push({code, level, detail, target: el && target(el)});
    const heading = find('h1');
    if (heading.length !== 1) add('h1', 'làm chậm', String(heading.length), heading[0]);
    const actions = find(primary);
    if (actions.length !== 1) add(actions.length ? 'multiple-primary' : 'no-primary',
        'làm chậm', actions.map(text).join(' | ') || '0', actions[0]);
    for (const el of find('main button:disabled, main :is(button,a,[role="button"])[aria-disabled="true"]')) {
        const described = (el.getAttribute('aria-describedby') || '').split(/\s+/).some(
            id => document.getElementById(id)?.textContent.trim());
        const hint = el.closest('.lg-field')?.querySelector('.lg-field__hint');
        if (!described && !el.title && !(hint && shown(hint) && text(hint)))
            add('disabled-no-reason', 'làm chậm', text(el) || el.getAttribute('aria-label') || el.name || '', el);
    }
    for (const el of find('main .lg-empty, main [data-empty-state]')) {
        if (![...el.querySelectorAll('a[href], button')].some(a => shown(a) && !a.disabled))
            add('empty-no-action', 'làm chậm', text(el).slice(0, 180), el);
    }
    const advice = /(?:thử lại|tải lại|hãy |vui lòng|kiểm tra|chọn |sửa |nhập |liên hệ|bấm |mở |điền )/iu;
    for (const el of find('[role="alert"], .lg-banner--error')) {
        const value = text(el);
        const key = el.dataset.messageKey || Object.keys(messages).find(k => messages[k] === value);
        if (value && !advice.test(value) && !el.querySelector('a[href], button') &&
            (key || el.matches('.lg-banner--error') || /lỗi|không thể|thất bại/iu.test(value)))
            add('error-no-recovery', 'làm chậm', key || value.slice(0, 180), el);
    }
    for (const el of find('.lg-chip--audit, .lg-chip--status, [data-status], [role="status"]')) {
        if (!text(el) && !el.querySelector('svg, img, [aria-label]') &&
            !el.getAttribute('aria-label') && !el.title && !el.children.length)
            add('color-only', 'làm chậm', '', el);
    }
    if (document.documentElement.lang.toLowerCase().startsWith('vi')) {
        const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
        for (let node; (node = walker.nextNode());) {
            const el = node.parentElement;
            if (!shown(el) || el.closest('script,style,template,code,pre,[lang="en"]')) continue;
            const copy = node.textContent.replace(/\b[\w.+-]+@[\w.-]+\b/g, '');
            const tokens = copy.match(/\b(?:HIGH|ERROR|owner|null)\b|\?\?[\w.-]+\?\?|\b(?:workspace|queue|dash|app\.nav|lrv|wb)\.[a-z][\w.-]*\b/g);
            for (const token of tokens || []) add('vi-copy', 'thẩm mỹ', token, el);
        }
    }
    return findings;
}"""


def error_messages(root):
    messages = {}
    bundle = root / "api/src/main/resources/messages_vi.properties"
    if bundle.exists():
        for line in bundle.read_text(encoding="utf-8").splitlines():
            key, sep, value = line.partition("=")
            if sep and re.search(r"(^|\.)(error|failed|invalid)(\.|$)", key):
                messages[key.strip()] = value.strip()
    return messages


def comparisons(before, after):
    def indexed(report):
        return {(row["surface"], row["role"], row["input"]): row for row in report["journeys"]}

    old, new = indexed(before), indexed(after)
    for key in sorted(old.keys() | new.keys()):
        left, right = old.get(key), new.get(key)
        label = "/".join(key)
        if not left or not right:
            yield f"{label}: thiếu số đo trong một lượt"
            continue
        status = f" ({left['status']} → {right['status']})" if left["status"] != right["status"] else ""
        yield f"{label}: click {right['clicks'] - left['clicks']:+d}, Tab {right['tabs'] - left['tabs']:+d}{status}"
    yield f"Vấn đề: {len(after['issues']) - len(before['issues']):+d}"


def baseline_markdown(report):
    lines = [
        "# Mốc chất lượng giao diện",
        "",
        f"Commit ứng dụng `{report['revision']}`. Thời gian chạy {report['seconds']:.1f} giây.",
        "",
        "Cờ: " + ", ".join(f"`{key}={value}`" for key, value in report["flags"].items()) + ".",
        "",
        *[note + "\n" for note in report.get("notes", [])],
        "| Giao diện | Vai trò | Đầu vào | Kết quả | Click | Tab | Trang | Giây | Lỗi console | HTTP ≥400 |",
        "| --- | --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |",
    ]
    for row in report["journeys"]:
        lines.append(f"| {row['surface']} | {row['role'].upper()} | {INPUT_NAMES[row['input']]} | {row['status']} | "
                     f"{row['clicks']} | {row['tabs']} | {len(row['navigations'])} | {row['seconds']:.2f} | "
                     f"{len(row['consoleErrors'])} | {len(row['httpErrors'])} |")
    if report["journeys"]:
        lines.extend(["", "## Hành trình", ""])
        ran = {row["role"] for row in report["journeys"]}
        lines.extend(f"- **{role.upper()}**. {description}." for role, description in SCENARIOS.items() if role in ran)
    for level in ("chặn", "làm chậm", "thẩm mỹ"):
        lines.extend(["", f"## {level.capitalize()}", ""])
        issues = [issue for issue in report["issues"] if issue["level"] == level]
        if not issues:
            lines.append("Chưa ghi nhận.")
        for issue in issues:
            detail = " ".join(issue["detail"].splitlines())
            line = f"- {issue['surface']} · {issue['role']} · {issue['page']} · {issue_name(issue)}"
            if detail:
                line += f" — {detail}"
            if issue.get("baselineImage"):
                line += f" [Ảnh]({issue['baselineImage']})"
            lines.append(line)
    return "\n".join(lines) + "\n"


def write_report(folder, report):
    (folder / "report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                                        encoding="utf-8")
    summary = baseline_markdown(report)
    (folder / "report.md").write_text(summary, encoding="utf-8")
    escape = html.escape
    issues = "".join(
        f"<li>{escape(i['level'])} · {escape(i['role'])} · {escape(i['page'])} · "
        f"<b>{escape(issue_name(i))}</b> {escape(i['detail'])}"
        + (f" <a href=\"{escape(i['image'], quote=True)}\">Ảnh</a>" if i.get("image") else "") + "</li>"
        for i in report["issues"]
    )
    pages = []
    for page in report["pages"]:
        shots = " ".join(
            f'<a href="{escape(v["image"], quote=True)}">{v["width"]} {escape(v["theme"])}</a>'
            for v in page["variants"] if v.get("image"))
        details = page
        pages.append(f"<details><summary>{escape(page['role'])} · {escape(page['page'])}</summary>"
                     f"<p>{shots}</p><pre>{escape(json.dumps(details, ensure_ascii=False, indent=2))}</pre></details>")
    counts = Counter(issue["level"] for issue in report["issues"])
    headings = ("Giao diện", "Vai trò", "Đầu vào", "Kết quả", "Click", "Tab", "Trang", "Giây", "Console", "HTTP ≥400")
    headers = "".join(f"<th scope='col'>{label}</th>" for label in headings)
    rows = []
    for j in report["journeys"]:
        cells = (j["surface"], j["role"].upper(), INPUT_NAMES[j["input"]], j["status"], j["clicks"], j["tabs"],
                 len(j["navigations"]), f"{j['seconds']:.2f}", len(j["consoleErrors"]), len(j["httpErrors"]))
        rows.append("<tr>" + "".join(f"<td>{escape(str(cell))}</td>" for cell in cells) + "</tr>")
    flags = ", ".join(f"<code>{escape(key)}={escape(value)}</code>" for key, value in report["flags"].items())
    totals = ", ".join(f"{count} {label}" for label, count in counts.items())
    notes = "".join(f"<p>{escape(note)}</p>" for note in report.get("notes", []))
    journey_data = escape(json.dumps(report["journeys"], ensure_ascii=False, indent=2))
    (folder / "report.html").write_text(
        '<!doctype html><html lang="vi"><meta charset="utf-8"><meta name="viewport" content="width=device-width">'
        '<title>Mốc chất lượng giao diện</title>'
        '<style>body{font:16px system-ui;margin:2rem auto;max-width:75rem;padding:0 1rem}'
        'pre{white-space:pre-wrap;overflow-wrap:anywhere;background:#edf0f3;padding:1rem}'
        'summary,li{margin:.3rem 0}table{border-collapse:collapse;width:100%;white-space:nowrap}'
        'th,td{text-align:left;border-bottom:1px solid #cbd5e1;padding:.45rem}'
        '.scroll{overflow:auto}</style><body><h1>Mốc chất lượng giao diện</h1>'
        f"<p><code>{escape(report['revision'])}</code> · {report['seconds']:.1f} giây</p><p>{flags}</p>{notes}"
        f"<h2>Hành trình</h2><div class='scroll' tabindex='0'><table><thead><tr>{headers}</tr></thead>"
        f"<tbody>{''.join(rows)}</tbody></table></div>"
        f"<details><summary>Chi tiết số đo và lỗi</summary><pre>{journey_data}</pre></details>"
        f"<h2>Vấn đề</h2><p>{escape(totals)}</p><ol>{issues}</ol>"
        f"<h2>Trang và ảnh</h2>{''.join(pages)}<p><a href='report.json'>JSON đầy đủ</a></p></body>",
        encoding="utf-8")



def baseline_images(folder, issues, destination):
    from PIL import Image

    destination.mkdir(parents=True, exist_ok=True)
    evidence = []
    deferred = []
    seen = set()
    for issue in issues:
        if not issue.get("image"):
            continue
        key = (issue["code"], issue["target"], issue["detail"])
        if key in seen:
            deferred.append(issue)
        else:
            evidence.append(issue)
            seen.add(key)
    for number, issue in enumerate((evidence + deferred)[:10], 1):
        with Image.open(folder / issue["image"]) as original:
            image = original.convert("RGB")
        if image.height > 1500:
            y = max(0, min(image.height - 1200, int(issue.get("targetY") or 0) - 260))
            image = image.crop((0, y, image.width, y + 1200))
        output = destination / f"{folder.name}-{number:02d}.png"
        while True:
            image.quantize(colors=128).save(output, optimize=True)
            if output.stat().st_size <= 200_000:
                break
            image.thumbnail((int(image.width * .8), int(image.height * .8)))
        issue["baselineImage"] = f"../images/ux/ux0/{output.name}"
