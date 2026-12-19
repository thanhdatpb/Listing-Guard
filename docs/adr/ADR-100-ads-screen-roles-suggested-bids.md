# ADR-100: The ads screen, ads roles and suggested bids

## Context

ADR-097 built Sponsored Products bulk files as a backend: ADMIN wrote templates and policy, `ads-export` was ADMIN only and
there was no screen. The company mindmap's branch B asks for a web form (B1.1, B1.2, C3.1), suggested bids for SKUs without ads
history (B3.1), a results screen (B4.2) and roles (C1.1, C1.2): project and brand leaders have full rights (assign work and do
it), an ordinary seller does their own work only, and ads need no approval step because the budget is managed elsewhere.

## Decision

- **Screen** `/app/ads` "Quảng cáo", shown only when `listing-guard.ads.sp.enabled` is on (default off): batches, the batch
  editor, template/index/suggested-bid uploads, rules, and the results of an exported batch. Business rules stay in the server.
- **Roles (provisional).** The account policy holds `roleMapping`: `PROJECT_ROLES` (default) maps LEAD to everything for the
  accounts of the project, SELLER to creating, editing, checking and exporting only batches they created or were assigned,
  REVIEWER to reading. ADMIN keeps everything. `ADMIN_ONLY` falls back to ADMIN writing alone; without projects the same
  applies. Another seller's batch answers "not found". There is no review or approval state for ads.
- **Assignment** is `ads_batch.assigned_to`, set by a lead or ADMIN to a seller of the project. It does not change the version.
- `exportRoles` is removed from the policy. A policy saved with it is read with the new defaults, so an account that had kept
  export to ADMIN becomes `PROJECT_ROLES` until someone chooses `ADMIN_ONLY`.
- **Suggested bids.** The file Amazon's three levels are typed into is made by hand and its format is unverified. It is read
  through aliases (`ads/bid-aliases.json`): keyword, low, suggested, high and optionally match type. Only those are stored,
  per account with the upload date; a new file replaces the old. Numbers with a comma or words, and two different bids for one
  keyword and match type, are refused. "Fill bids" sets the level chosen for the batch (default from the policy) on new positive
  keywords, rounded to 0.01 and clamped to the marketplace's bid limits. A keyword without a suggestion keeps its bid, else its
  ad group's, and is reported "Nên xem". A bid is never invented. Updates are not filled: that would be bid optimisation.
- **SKU admission now enforces what ADR-097 described.** The implementation did not check that a SKU is live. It now does: the
  marketplace's live state where one is known, else the listing status LIVE, and not discontinued. A variation parent cannot be
  advertised. The screen says which reason applies.
- A preview of an uploaded XLSX (sheets, first rows, column reading) stores nothing; the file is sent again to save it.
- Migration V96 adds `assigned_to`, `bid_level` and `ads_bid_suggestion`; tenant export and erase include the new table.

## Limits and follow-up

The role mapping and the suggested-bid layout need the company's confirmation. Templates, results files and Amazon acceptance
remain unverified as in ADR-097. The results screen leaves a place for hints about errors; they are a later change. Sponsored
Brands, Sponsored Display, performance reports, bid optimisation and any Ads API call stay out of scope.
