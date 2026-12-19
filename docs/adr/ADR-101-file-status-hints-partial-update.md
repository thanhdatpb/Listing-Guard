# ADR-101: File status, error hints from leads, and a partial update of the changed cells

## Status

Proposed. Partial update is not verified with a real upload; the report and ads results formats are still unverified (ADR-097, ADR-098).

## Context

Three gaps remain that need no company data. Nobody sees in one place what happened to each produced file. Hints for error codes sat in a
properties file that only a release could change. A partial update wrote every cell of a row, so a value that had not changed could overwrite
what was edited on the marketplace.

## Decision

### File status

- The tab **Trạng thái file** under Xuất file (`/app/export/files`) lists flat files, removal files and ads bulk files, newest first: time,
  person, account, kind, rows, status. At most 200 files; filters by account, kind and status.
- The status is derived, never typed. No report or results file attached: "Đã xuất, chờ kết quả Amazon". Attached with no `ERROR`: "Hoàn tất".
  Otherwise "Có lỗi (n)", which links to the stored report or to the batch with its results.
- For a flat or removal file the newest attached report decides. Its errors are all the errors of that report, not only those of rows that
  matched a listing. Rows with an unknown level are counted beside the status, because they are not counted as errors.
- The uploader of a Processing Report chooses the export it belongs to; the default is the nearest earlier export of the account. The link is
  `workspace_feed_report.export_log_id`. `workspace_export_log` still holds no SKU.
- For an ads file every stored result row is an error, so results with no row mean "Hoàn tất". Ads files made before V97 name no person.
- Listings marked as posted to Etsy are not files and are not listed.

### Error hints

- Table `workspace_error_hint` (V97): scope (`FLAT_FILE_REPORT` or `ADS_RESULTS`), error code, optional text the message contains, hint,
  author and time; per client, optionally per project. It replaces `feed-report-hints.properties`. Nothing is seeded: a hint comes from a real case.
- A row gets one hint: the code is equal (case ignored) and the message holds the asked text. A hint of the project wins over one of the whole
  company, then the longer asked text, then the newer hint. The raw Amazon message is always shown beside it.
- A lead manages the hints of their project; `ADMIN` and `OWNER` manage all, and only they write hints for the whole company, because such a
  hint is shown in projects the lead does not lead.
- The workspace export writes `error-hints.json`; workspace purge removes the table.

### Partial update of the changed cells

- The option **Chỉ ghi ô đã đổi** is offered for a bulk file of the "new or changed" scope when the list of the operation column of every
  template in the file holds a partial update (`partial_update_values` in `workspace/standard-targets.yaml`). The value written is the
  template's own; it is never guessed.
- A row carries the key columns (SKU, parent SKU, parent/child, variation theme, relationship type, product type, operation), the columns
  *Data Definitions* marks "Required" or required for a partial update, and the cells that differ from the version of the last export (the
  history entry with that `exported_hash`). Every other cell is blank. A column that is only conditionally required is not included.
- A row never exported goes in full with its own operation. A row whose last exported version is gone from the history goes in full as a
  partial update, and the preview names it. A stopped row is written as a delete, as before.
- A cell that was emptied stays blank, so the marketplace keeps the old value; the preview counts these cells.
- `workspace roundtrip --simulate-only-changed-cells --simulate-previous=<file>` shows which cells would be written for a real template.

## Consequences

- A status says what was uploaded to Listing Guard, not what Amazon did. A file whose report nobody uploads waits for ever.
- A hint typed by a lead is company text in the database; it must not hold buyer data.
- Whether Amazon leaves blank cells of a partial update unchanged, and which columns it needs, must be tried with a real upload before the
  option is relied on.
