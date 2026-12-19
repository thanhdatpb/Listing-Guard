# ADR-097: Template-driven Sponsored Products bulksheets

Amended by [ADR-100](ADR-100-ads-screen-roles-suggested-bids.md): the screen, roles (replacing the ADMIN-only `ads-export`
default) and suggested bids.

## Context

The company mindmap's branch B needs local campaign planning and a file that a person uploads in the Ads console.
Layouts vary. The uploaded results format and company naming rule have not been verified against a real file.
This module must make no marketplace requests and must never retain downloaded spend, sales or performance cells.

## Decision

- Phase 1 is backend only, disabled unless `listing-guard.ads.sp.enabled` and workspace are enabled. Internal `/app-api/ads`
  endpoints additionally use the existing app nav/session/CSRF/role resolver. There is no menu or UI screen.
- Headers are read with `workspace-sheets`, using `ads/sp-aliases.json`. Admins select the sheet and 1-based header row.
  Duplicate aliases fail instead of picking a column. Column positions never occur in Java. `Bid` and `Ad Group Default Bid`
  are separate fields. Unknown columns stay in the header and their exported cells are blank.
- Only headers, column maps and resolved list values are stored in an immutable account template version. No uploaded file is
  retained. Export writes a fresh XLSX table in the template's column order, with text cells for IDs and names; no external links,
  macros, formula cells, other sheets, performance values or Excel presentation are copied.
- Excel list validations are authoritative. For unresolved/absent lists, an admin can explicitly provide `validValues` on upload.
  Campaign bidding strategies and keyword match types require such a list before export; no Java fallback enumerations are invented.
- Current rows carry configured Product/Entity/Operation values. Legacy rows use configured Record Type labels and a blank Record ID
  for Create, a downloaded Record ID for Update. This legacy ID convention needs verification with a real template before production use.
  `ads/sp-values.json` describes the two dialects; supported operations remain Create/Update only. Negative keyword updates support state,
  not a bid. New children always use exact case-sensitive campaign/group names; every Create ID is blank, including parent IDs.
- `ads_*` tables (V93) keep tenant and seller account composite foreign keys. Entity tables have typed plan fields. A downloaded
  entity index is an allowlisted projection of identity names (including keyword/match/SKU), IDs, kind and state only. The indexed
  identity digest bounds PostgreSQL index-key size; Java identities use length-prefixed exact components. There is no performance schema.
- The account policy is configuration: US/USD limits initially come from `ads/sp-policy.json`; other marketplace codes have no defaults.
  An admin replaces account policy through the policy endpoint. Naming uses known tokens, quoted literal text and bounded matching;
  a mismatch is WATCH. The example is provisional, not a confirmed company standard.
- Findings use FIX/WATCH/OK and keys in both message bundles. FIX means “Cần sửa ngay” and blocks export. Brand keyword findings
  default to WATCH (“Nên xem”), show the matched mark, and use neutral wording; the account can raise the level to FIX. Matches
  are screening signals, not ownership or legal determinations. The existing phrase service handles quotas and local catalog lookup.
- SKU admission reuses `WorkspaceListings`, `ListingStatusService`, stored audit data and `ListingAttention`. A SKU must be live in
  the same seller account. A missing/stale/incomplete check or current error blocks it, even if an old gate override exists.
  Eligibility is checked when saving and again when exporting. No listing check is implemented in this module.
- `ads-export` is an independent permission, ADMIN only by default; template/policy management stays ADMIN only. Account visibility
  still goes through `WorkspaceAccess`, including project visibility. A policy can explicitly allow other client roles later.
- All writes lock the seller account, as listing writes do. Draft edits require the batch version. Export validates current policy,
  listing eligibility and template lists in the transaction, and performs keyword screening in isolated transactions, then writes XLSX, immutable batch state and a counts-only
  log. A blocked export writes no export state/log. Exported batches cannot be edited or exported twice; create another batch instead.
- Results are parsed through aliases and attach only to a unique kind + downloaded ID, or a complete exact name identity.
  Updates use the export-time identity snapshot, so later index replacements cannot retarget old results. Ambiguous/unmatched errors
  are retained explicitly. File row numbers are provenance, never matching keys. Errors are bounded; raw result files are discarded.
- Tenant data export/erase includes ads tables through the existing workspace data commands.

## Limits and follow-up

Synthetic workbooks prove functional behavior, not Amazon acceptance. A real template is required before Phase 2 and before enabling
production export. Results/error aliases and legacy operation/date/entity conventions must be confirmed in that review. CSV results
are not supported in v1; XLSX only. Unknown result entity kinds remain unmatched. Result imports do not invent or activate entity IDs;
an admin imports a fresh console download for subsequent Updates.

There is no Sponsored Brands/Display, performance reporting, optimization, Ads API, scraper, marketplace upload or background network job.
UI, campaign budget recommendations, and new marketplace defaults require separate work.

Open company questions: which ad types are used; who owns the naming rule; where bids for new SKUs come from;
what the brand-keyword policy is; which roles may export. An account brand is not proof that a catalog mark belongs to the company;
all catalog matches remain visible for review until a verified ownership policy exists.

## Review correction after PR #300

The [review](../implementation/ads-sp-review.md) records implementation bugs and regression coverage. Screening calls use independent
transactions so a proxied service refusal cannot leave batch validation rollback-only; successful lookups keep their existing quota charge
when a later export is blocked. The adapter reuses phrase preparation/normalization and fans out normalized results to repeated keywords
across groups, with chunks bounded by the fuzzy budget. Index imports and later validation reject inconsistent IDs. Informational names
are read fallbacks, not writable aliases. Results may match unambiguously without Entity or without Error Message when Error Code exists.
