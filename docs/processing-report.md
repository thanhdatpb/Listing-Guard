# Processing Report import

The `/app/export/feed-report` screen accepts a Processing Report for an Amazon seller account. The original file is not stored. Each message is kept with its raw text, matched by `(client, account, SKU)` and shown beside its listing. A SKU outside Listing Guard appears under **SKU không thuộc hệ thống**. A report never changes listing status or makes a listing LIVE. A message without a SKU is shown under **Lỗi chung của file**. A level that is not recognised is kept as written, counted as a warning and as **Mức chưa rõ**. **Các lần tải trước** lists the last 50 uploads of the chosen account; opening one shows the stored messages again. Uploading needs the export permission of the account (403 without it).

The report format is **unverified**. Header aliases live in `api/src/main/resources/feed-report-header-aliases.properties`. An unknown or ambiguous layout is rejected with its header names. Hints are empty by default: a lead or an admin adds one under **Cài đặt → Gợi ý xử lý lỗi**, or from a row with **Thêm gợi ý cho mã lỗi này**, only from a real case ([ADR-101](adr/ADR-101-file-status-hints-partial-update.md)). The uploader chooses the export a report belongs to (default: the nearest earlier one), which sets the status of that file under **Xuất file → Trạng thái file**. Windows-1252 text needs an explicit encoding selection.

The workspace admin export includes `feed-reports.jsonl` and `feed-report-rows.jsonl` when reports exist. Workspace purge removes both tables with the other workspace data.

## Local-only check with a real report

Put a company report in a folder **outside this repository**. Set `LISTING_GUARD_REPORT_CHECK_FILE` to its absolute path. Optionally set `LISTING_GUARD_REPORT_CHECK_ENCODING=windows-1252` for a legacy text file. Run from the repository root:

```powershell
$env:LISTING_GUARD_REPORT_CHECK_FILE = 'C:\private-reports\report.txt'
$env:MAVEN_OPTS = '-Xmx512m'
.\mvnw.cmd -pl api -am '-Dskip.web=true' '-Dtest=FeedReportLocalCheckTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

The test prints only layout, row and severity counts, and header names. It refuses a path inside the repository. Do not attach the report to an issue or commit it.
