# ADR-098: Import Processing Report messages into the listing workspace

Status: Proposed (2026-12-19)

## Context

Amazon's report layout has not been checked against an accessible Seller Central document or a real company report. The workspace already has a bounded sheet reader and account scoped SKUs. Export logs contain counts and intentionally contain no SKU.

## Decision

Accept only layouts recognized from named header aliases in `feed-report-header-aliases.properties`: a message row table or a returned template with explicit processing status and message columns. Case, spaces, `_` and `-` in a name do not matter. Header rows are looked for only until a layout is found in a sheet, so a data row is never read as a header. Reject unknown or ambiguous layouts and include the header names in the refusal. The names in the alias file are unverified; a reviewer adds observed real names after a local check. Windows-1252 requires an explicit encoding choice.

V94 stores one `workspace_feed_report` per upload and one `workspace_feed_report_row` per message; V95 adds the label of an unrecognised level. (V94 was written as V92; V93 reached `main` first, and a migration takes a number above those already there, which `MigrationOrderTest` checks.) Both are tenant scoped and included in workspace purge. The uploaded bytes are discarded. Match each row by the selected account and SKU; keep unmatched rows separate. Retain the listing content hash at match time. The latest report with an ERROR is current only while that hash still matches. Report import never changes status.

A row with a message and no SKU is a message about the whole file. It is stored with `sku = ''` (the column stays `NOT NULL`, and an empty SKU is never a listing's), is shown as "Lỗi chung của file" and is in neither the matched nor the unmatched count. A level the parser does not know does not reject the report: the row is stored as `WARNING` with the report's own label in `raw_level`, and the summary counts it as "Mức chưa rõ". Past uploads of an account are listed newest first (at most 50), with counts, file name and time only; opening one reads the stored result again. The existing status transition returns a listing to draft; it applies the same permission and review rules as other changes. LIVE remains a manual action on the Posted screen.

## Consequences and follow up

Since ADR-101 the hints are a table that leads fill, and the uploader chooses the export a report belongs to. The raw Amazon message is always shown. Hints start empty and require review against company reports. Synthetic fixtures prove parser behavior, not actual Seller Central compatibility. A reviewer must run the local header and count check against a real report outside the repository before declaring format support. The report import has no marketplace network access.
