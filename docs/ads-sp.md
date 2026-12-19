# Sponsored Products bulk files — backend Phase 1

Disabled by default. No Ads credentials or network client is needed. [ADR-097](adr/ADR-097-sponsored-products-bulksheets.md)
records the assumptions and unverified formats. The [flow diagram](images/ads-sp-flow.md) shows the local boundaries. The account must be an enabled Amazon workspace seller account.

Enable `listing-guard.ads.sp.enabled=true` with the existing workspace, Console, app nav, projects and Console workspace mode.
Keywords also need `listing-guard.phrase-screening.enabled=true` and the existing trademark plan/quota. Session authentication,
CSRF and current database roles are identical to other `/app-api` operations. `ads-export` defaults to ADMIN only.
All routes below start with `/app-api/ads/accounts/{account}` and return the standard `AppResponse` envelope, except XLSX export
and RFC 7807 failures. Account policy/template writes require ADMIN; batch writes, screening and export require `ads-export`.

| Method | Suffix | Input / result |
| --- | --- | --- |
| GET / PUT | `/policy` | Read / replace `AdsModels.Policy`: naming pattern, maximum campaigns/file, brand finding level, marketplace currency/budget/bid bounds, client roles allowed to export |
| POST | `/names` | Token-value JSON object → proposed name; does not save anything |
| POST | `/templates` | Multipart `file`, `sheet`, `headerRow` (1-based, default 1), `index` (default false), optional JSON part `validValues` → immutable template ID/map and index count |
| GET / POST | `/batches` | Summaries (newest 200) / `Draft` JSON → saved batch |
| GET / PUT | `/batches/{batch}` | Read / replace draft with `?version=N`; rows carry stable UUIDs |
| POST | `/batches/{batch}/validate` | Findings; may use existing screening quota; does not export |
| POST | `/batches/{batch}/export?version=N` | Revalidate → `ads-sp.xlsx`; a FIX returns 422 with findings and leaves the draft unchanged |
| POST | `/batches/{batch}/results` | Multipart XLSX `file`, `sheet`, `headerRow` → matched/ambiguous/unmatched error rows |
| GET | `/batches/{batch}/results/{result}` | Read an attached result, scoped to that batch/account |

Workflow:

1. An ADMIN uploads a blank template or downloaded bulk file. Set `index=true` only for a downloaded file containing real IDs.
   This atomically replaces the account index after the whole file parses successfully. The template keeps headers/lists only.
2. For absent dropdown definitions, supply the confirmed values, for example a synthetic list
   `{"matchType":["Exact"],"biddingStrategy":["Synthetic Fixed"]}`. Never infer real values from this example.
3. Create a draft with account marketplace code (US is the configured default marketplace, currency USD), name and rows.
   Row entity is CAMPAIGN/AD_GROUP/PRODUCT_AD/KEYWORD; operation CREATE/UPDATE; state ENABLED/PAUSED/ARCHIVED.
   A campaign Create needs budget, start date, targeting AUTO/MANUAL and a template-valid bidding strategy. Ad groups need
   default bid; positive keywords need bid and a template-valid match type. Negative keywords use `negative=true`.
   Product ads need a SKU passing the existing listing gate in this account. Campaign/group references are case sensitive.
4. Inspect all findings; FIX blocks, WATCH advises. Export checks again, including keyword marks and configured marketplace limits.
   Updates resolve IDs from the imported index and write only bid/budget/state changes, alongside identity columns.
5. Upload the file by hand in Ads console. Upload the downloaded XLSX results here to attach errors. Import a new entity index
   before planning later updates. Exported plans are immutable; this module never sends them to Amazon.

Configuration lives in `api/src/main/resources/ads/`: aliases, dialect labels and initial policy. Account policy overrides the initial
policy as a whole; preserve desired marketplace entries when replacing it. No non-US fallback exists. The naming example is provisional:
`[SKU][ddmmyy][firstname][type]-[subtype]-[kw/ASIN][desc]`. The generator requires every referenced token and six digits for `ddmmyy`.
Names that fail the pattern are WATCH, never automatically changed. Marketplace limits and valid-value lists are data, not Java constants.

Uploads use the workspace's byte, row, column and zip bounds and require XLSX. Set the servlet multipart limits consistently with workspace
limits. JSON bodies retain the normal API body bound. No bulk file is partially imported or truncated. A template version is pinned to each
batch; replacing a template affects new batches. Result messages are limited to 2,000 characters and codes to 200.

The synthetic test suite covers both layouts, index projection, update restrictions, limits, account isolation, permission defaults,
export state, clean-workbook output and error attachment. Use a scoped run:

```sh
./mvnw -B -pl api -am -Dskip.web=true '-Dtest=Ads*Test' -Dsurefire.failIfNoSpecifiedTests=false test
```

Before production use: obtain a real template and results file, confirm all exported labels/date conventions in the Ads console,
and resolve ad types, naming ownership, new-SKU bid source, brand keyword policy and export roles. Phase 2 is intentionally absent.
