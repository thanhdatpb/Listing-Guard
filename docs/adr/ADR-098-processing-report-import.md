# ADR-098: Import Processing Report messages into the listing workspace

Status: Proposed (2026-12-19)

## Context

Amazon's report layout has not been checked against an accessible Seller Central document or a real company report. The workspace already has a bounded sheet reader and account scoped SKUs. Export logs contain counts and intentionally contain no SKU.

## Decision

Accept only layouts recognized from named header aliases in `feed-report-header-aliases.properties`: a message row table or a returned template with explicit processing status and message columns. Reject unknown or ambiguous layouts and include the header names in the refusal. The names in the alias file are unverified; a reviewer adds observed real names after a local check. Windows-1252 requires an explicit encoding choice.

V92 stores one `workspace_feed_report` per upload and one `workspace_feed_report_row` per message. Both are tenant scoped and included in workspace purge. The uploaded bytes are discarded. Match each row by the selected account and SKU; keep unmatched rows separate. Retain the listing content hash at match time. The latest report with an ERROR is current only while that hash still matches. Report import never changes status. The existing status transition returns a listing to draft; it applies the same permission and review rules as other changes. LIVE remains a manual action on the Posted screen.

## Consequences and follow up

The raw Amazon message is always shown. Hints start empty and require review against company reports. Synthetic fixtures prove parser behavior, not actual Seller Central compatibility. A reviewer must run the local header and count check against a real report outside the repository before declaring format support. The report import has no marketplace network access.
