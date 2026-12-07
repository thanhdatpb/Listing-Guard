<h1>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/design/logo/lockup-horizontal-reverse.svg">
    <img src="docs/design/logo/lockup-horizontal.svg" alt="Listing Guard" height="40">
  </picture>
</h1>

Input format adapters: [docs/adapters.md](docs/adapters.md)

[Official agent skill](docs/agent-skill.md)

[![CI](https://github.com/thanhdatpb/Listing-Guard/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/thanhdatpb/Listing-Guard/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/thanhdatpb/Listing-Guard?label=release)](https://github.com/thanhdatpb/Listing-Guard/releases/latest)
[![License](https://img.shields.io/github/license/thanhdatpb/Listing-Guard)](LICENSE)
[![GHCR image](https://img.shields.io/badge/GHCR-listing--guard-2496ED?logo=docker&logoColor=white)](https://github.com/thanhdatpb/Listing-Guard/pkgs/container/listing-guard)

Self-hosted pre-publish compliance API for Etsy and Amazon listings: deterministic rules, explainable trademark risk, built for sellers, tools and AI agents.

**Latest release notes: [v0.11.0](docs/releases/v0.11.0.md)**. The latest published tag remains v0.10.0 until
v0.11.0 is tagged and the release workflows finish. The target image is `ghcr.io/thanhdatpb/listing-guard:0.11.0`
for `linux/amd64` and `linux/arm64`. Deploy by version tag.

![System architecture: clients and integrations call the Listing Guard API, which uses versioned rulesets, catalog data, PostgreSQL and operational jobs.](docs/images/architecture-overview.svg)

The API checks listings and returns findings with their source, field and evidence. Separate endpoints screen variation families, buyer personalization text and listing images. The optional role-based app includes a session-scoped, no-workspace [Quick Check Listing tab](docs/adr/ADR-087-quick-check-listing.md) built on the same row-check service as the bulk console.
Sellers can compare edits and reopen saved check results in the [console history](docs/edit-mode.md).
An optional, off-by-default console button proposes rewrites that only appear after the rules and the trademark check accept them ([LLM suggestions](docs/llm.md)); with `max-rounds` above 1 it asks the model again, with the reasons the checks gave ([ADR-050](docs/adr/ADR-050-rewrite-repair-rounds.md)).
The API stores results in each client's scope; optional plans, quota and fix/readiness output are disabled by default.
Trademark checks require an operator loaded catalog, and image checks are disabled by default with thresholds still unverified.
The optional console keeps magic-link sign-in by default and can use verified Cloudflare Access identities without SMTP (ADR-027).
Listing Guard suggests and reports. It never edits or publishes a listing and does no SEO.

Optional [phrase screening](docs/phrase-screening.md) batches up to 2,000 seller keywords or print-text phrases with catalog and watchlist evidence.
Optional [listing workspace](docs/workspace.md) (off by default, ADR-059) keeps listings per seller account, with templates in versions and imports from Excel, Google Sheets, TSV or pasted cells.

The pilot console includes a keyword CSV and print-text screening workflow with session-scoped exports ([guide](docs/pilot-seller-guide.md)).

- [Demo workspace on Docker Desktop](docs/demo.md)

## What it checks

State of v0.11.0. "Ready" means it works and its tests pass, within the evidence status of the last column; this release still needs its Oracle A1 and Cloudflare deployment smoke test.

| Endpoint or capability | What it does | Availability | Evidence status |
|---|---|---|---|
| `POST /api/v1/checks` | Deterministic Etsy and Amazon listing rules | Ready | Each rule carries `verified`, `secondary` or `unverified` sourcing; Amazon rules are WARNING only |
| `POST /api/v1/listing-edits` | Compares a listing before and after a revision: changed fields, new, changed and remaining findings ([guide](docs/edit-mode.md)) | Ready | Runs the listing, trademark and optional variation packs, so their evidence status applies; comparison text is not stored |
| `POST /api/v1/trademark-checks` | Explainable mark matches against the configured versioned catalog | Needs a `READY` catalog (`503` otherwise, `200 INCOMPLETE` for a client with a watchlist entry) | Reference warning, not a legal conclusion; trademark rules and product classes are unverified; the false-positive rate on the real catalog is not measured |
| `GET`/`PUT /api/v1/trademark-watchlist` | A client's own list of marks (team names, nicknames, slogans), scanned by every trademark check; works with no catalog ([guide](docs/watchlist.md)) | Ready | The client's own data; findings are marked `WATCHLIST`, `INCOMPLETE` without a catalog |
| `POST /api/v1/variation-checks` | Checks parent/child variation structure, combinations and SKUs | Ready as hints | No rule is verified; findings are WARNING or INFO, never ERROR |
| `POST /api/v1/personalization-screenings` | Screens buyer-entered text against a print profile and the trademark catalog | Runs, but **placeholder profiles** | The shipped print profiles and personalization rules use invented values; text is personal data and is not stored or repeated |
| `POST /api/v1/image-checks` | Checks image properties for Etsy or Amazon | Off by default | Shipped marketplace thresholds are unset; results are INCOMPLETE; images are not recognized for marks, logos or text; not safe for an untrusted caller |
| `POST /api/v1/feedback`, `GET /api/v1/feedback/stats` | Records a verdict on a finding and reads the counts ([guide](docs/feedback.md)) | Ready | What reviewers reported, not a measured precision; no listing text is stored |
| `GET /api/v1/rulesets/{marketplace}/limits`, `GET /api/v1/capabilities`, `GET /api/v1/input-adapters`, `GET /api/v1/usage`, `GET /api/v1/reports/summary` | Reads limits, deployment capabilities, input formats, plan and usage, and stored-result counts | Ready | Read-only; reports do not read listing text; the Shopify input format is experimental |
| `POST /api/v1/policy-checks`, `GET /api/v1/policy-checks/{id}` and AI Workbench | Etsy policy analysis with code-verified citations | **Experimental, off by default** | Scripted providers and offline fixtures tested. Real-provider evaluation and approved retention are pending. |
| ReviewCase API and Review Queue | Tenant-scoped review, explicit writer grants and audit | **Experimental, off by default** | Console access also requires the Console flag. |
| Verified cases | Curated cases and tenant-scoped similar-case search | **Experimental, off by default** | Requires Review Queue and reviewer grant. |
| Policy impact | Proposed reports from approved snapshots and manual re-audit | **Console-dependent, experimental** | The Console is off by default. Reports require operator-supplied snapshots. |
| POD Readiness | Versioned profiles, supplier CSV import and independent marketplace, trademark and production results | **Console-dependent, experimental** | Disabled in the pilot sample. Shipped manufacturer limits are unverified. |

| Beyond the endpoints | Availability | Evidence status |
|---|---|---|
| Console (check, bulk check, history, re-audit, watchlist, statistics, report, API keys; Vietnamese and English) | Optional, off by default | Integration tests and a look at screenshots; not tried with a real SMTP server or Cloudflare Access team; the Vietnamese copy needs a native reader |
| [Seller pilot and onboarding](docs/pilot-setup-checklist.md) | Opt-in Cloudflare Access Console with Vietnamese by default | Readiness page, account import and weekly reporting. The real owner-based catalog gate is pending. |
| [Bulk Sheet content scope](docs/bulk-check.md) | Defaults to content in pilot and full elsewhere | Missing Sheet columns are listed as unchecked. Single listing and API checks still use full scope. |
| [Quick Check Listing tab (ADR-087)](docs/adr/ADR-087-quick-check-listing.md) | `LISTING_GUARD_APP_QUICK_CHECK_ENABLED`, off by default | Session-scoped scan, deterministic row levels, verified fixes, held/clean export and count-only daily metrics; uses the shared bulk row service. |
| [Owner-based catalog](docs/catalog-activation-runbook.md) | Optional catalog rebuild and activation | Parquet schema verified. The threshold, owner-name matching and 47 probes on the real catalog have yet to be measured or validated. |
| [Periodic re-audit](docs/reaudit.md) | Ready in the console | The first run of a scope has nothing to compare with |
| [Listing workspace (ADR-059)](docs/workspace.md) | Optional, off by default | Has the editor, new listing, clone, history and the ready-to-export gate (ADR-062). Exports by account template (ADR-063, see below). Real Amazon templates are unverified; imports and mappings use synthetic workbooks. |
| [Content hygiene and clone-leftover rules (ADR-039)](docs/rulesets.md#content-hygiene-and-clone-leftover-rules-adr-039) | Optional: ruleset versions `etsy-2026-12b`/`amazon-2026-12d`, and `LISTING_GUARD_WORKSPACE_AUDIT_CLONE_LEFTOVER` (both off by default) | Ten internal WARNING rules (encoding, placeholders, blanks, brackets, repeated words, capitals, and size, quantity, recipient or product told two ways) and a comparison of a clone with its original in the audit. Synthetic cases only: **not verified with a real Amazon template**; false-positive rate on real listings not measured. |
| [Unified listing page, test of unsaved text and feedback on workspace findings (ADR-068)](docs/workspace.md#17-trang-listing-hợp-nhất-kiểm-thử-trước-khi-lưu-và-phản-hồi-adr-068) | `LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED`, off by default; needs the workspace, and the audit for the findings | One page to read and edit an Etsy listing or an Amazon listing without a parent, with the gate and the findings beside the form, a test of unsaved text that writes nothing (up to 65 listings for the set page), feedback on a saved finding that counts in the project's rule profile, and previous/next in the list that was opened. Flag off: the detail and edit pages are what they were. Tested on a local PostgreSQL, in Chromium and on synthetic data; not tried with a seller, and the Etsy options block is a guess until a real Etsy file shows its columns. |
| [Family SKU patterns, added children and export by scope (ADR-070)](docs/workspace.md#19-mẫu-sku-thêm-child-xuất-theo-bộ-và-thay-đổi-chưa-xuất-adr-070) | `LISTING_GUARD_WORKSPACE_FAMILIES_VARIATIONS_ENABLED`, off by default; needs the families and the projects | SKU patterns per project with a locked counter, children added to a set in three steps, export of a set by scope (all, new or changed, with findings), the screen "Changes not exported" with the difference against the exported version, customize by set |
| [Amazon product families (ADR-069)](docs/workspace.md#18-bộ-sản-phẩm-amazon-adr-069) | `LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED`, off by default; needs the workspace and the unified listing page | A parent and its children as one thing: the list has a row for each family (switch by family / by listing), a grid page edits the whole family (a column that every child shares is edited once, a cell is copied to the family, a column is filled from a template such as `{base} - {color}`, each previewed), marks the cells the checks found something in, saves every changed listing in one transaction with a 409 that lists every colliding cell, moves the status and the person responsible of the family as a whole through the gate, and keeps the history of the saves. Flag off: the list, the detail page and the editor are what they were. Tested on a local PostgreSQL and on synthetic data; not tried with a seller or a real Amazon file. |
| [Projects, brands and project roles (ADR-066)](docs/workspace.md#15-project-brand-và-vai-trò-adr-066) | `LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED`, off by default; needs the workspace | Projects with brands, people (seller, reviewer, lead) and settings, the client role OWNER, a project picker, project-scoped lists, exports, audit and alerts (a project not allowed is a 404), a watchlist per project, a brand warning at import, a move of a person's listings, and `project import` from CSV. Flag off: the Console is unchanged byte for byte. Tested on a local PostgreSQL and synthetic data; the Vietnamese and English copy needs a native reader. |
| [Console UI foundation and performance budget (ADR-065)](docs/adr/ADR-065-console-ui-foundation-and-performance-budget.md) | On, with nothing to switch for the pages, the CSS layers, the cache and the V62 indexes; the style guide `/console/_components` is off (`LISTING_GUARD_CONSOLE_STYLE_GUIDE_ENABLED`); `LISTING_GUARD_CONSOLE_HOME_CACHE_TTL` defaults to `0s` | Component library, CSS in layers, ES modules, long cache and gzip for the console files, trigram search for the listing list. Measured on one machine with 100,000 synthetic listings ([numbers](docs/deploy-readiness.md#console-hiệu-năng-adr-065)); not measured on Oracle A1 or with real data. The classic home page still sends 25 SQL statements (budget 15) unless the home cache is on. |
| [Workspace-first console mode (ADR-064)](docs/workspace.md#14-chế-độ-console-workspace-adr-064) | `LISTING_GUARD_CONSOLE_MODE=workspace`, needs the workspace; default `classic` is unchanged byte for byte | Menu and home start from the listing workspace; the Sheet tools are hidden (404); import for ADMIN; watchlist-only clients are not blocked; "needs to be exported again"; quote option for text pasted into a Sheet. Menu order not yet tried with real sellers. |
| [Workspace export by account template (ADR-063)](docs/workspace.md#12-xuất-theo-template-của-tài-khoản-adr-063) | Optional, off by default | Copy of the account's own template (`.xlsm`/`.xlsx`, macro kept), tab-delimited `.txt`, text to paste into a sheet, Amazon Custom, Etsy copy panel; gate by cause. Tested on synthetic files only: **not verified with a real Amazon template** (`workspace roundtrip` checks one on your computer). |
| [Workspace editor and cloning (ADR-062)](docs/workspace.md#11-trình-soạn-tạo-mới-nhân-bản-adr-062) | Optional, off by default | Editor, new listing, clone, history, "ready to export" gate and import conflicts, tested on synthetic files, on PostgreSQL 16 with pgvector and in Chromium (the screenshots above). Column pairing between two real Amazon templates is unverified. |
| [Background audit, inline highlights and e-mail alerts (ADR-061)](docs/workspace.md#9-rà-nền-tô-đỏ-và-email-adr-061) | Optional, off by default | No performance measurements on PostgreSQL with the real trademark catalog. E-mail has not been tried with a real SMTP server. |
| [LLM judge and rewrite suggestions](docs/llm.md) | **Off by default**; free tiers | Not measured on real claims; a verified suggestion is not legal clearance |
| `hf-convert`, `trademark-import`, `batch-check`, `backtest`, `policy-diff` | Ready as jobs | `hf-convert` ran on one build of the dataset; `backtest` has not been run on a real labelled file |
| `uspto-convert`, `uspto-sync`, `tsdr-status` | Offline modes only | Unverified against real USPTO data; the downloads are off and unverified |
| MCP server (nine read-only tools) and Java SDK | Ready | The MCP HTTP transport has no authentication |

Rule sources stay labeled as they are in the rulesets; no unverified limit is presented as official. The trademark result includes its disclaimer and is not legal advice. The image checker does not identify logos, text or marks. A missing finding is not marketplace approval.

Optional trademark calibration groups lowered common-word matches and preserves their evidence. [Setup and rollback](docs/trademark-catalog.md#bật-hiệu-chỉnh-trademark-theo-tier)

## How a check flows

![Seven numbered steps show a listing request moving from a client through the Cloudflare edge and Tunnel to the API, cache, pack and PostgreSQL, then returning findings and evidence; the diagram also shows pre-publish and pre-production patterns and the trademark catalog pipeline.](docs/images/request-flow-and-data.svg)

1. A client sends `POST /api/v1/checks` with `X-API-Key`.
2. Cloudflare terminates HTTPS and the Cloudflare Tunnel forwards the request to the Oracle A1 Docker Compose deployment (Cloudflare Access protects only `/console/*` and `/health`; `/api/v1/*` is protected by the API key and the rate limit).
3. The API validates the client's API key and applies per-client rate limiting and optional plan/quota checks.
4. The cache identity includes the client, marketplace, pack, input hash, ruleset version and `analysisVersion`.
5. On a cache miss, the API runs the requested pack using its declared ruleset and analysis version.
6. The result and findings are stored under the authenticated client in PostgreSQL; only hashes and bounded evidence are stored for retained sensitive packs.
7. The API returns the findings and evidence, with the ruleset and analysis versions and any applicable disclaimer.

## Giao diện

The console is the page a seller or a lead works in: English by default (set `LISTING_GUARD_CONSOLE_DEFAULT_LOCALE=vi` for a Vietnamese deployment) with a switch, light and dark, built on one set of
design tokens ([ADR-040](docs/adr/ADR-040-console-visual-identity-and-design-system.md),
[ADR-041](docs/adr/ADR-041-console-work-pages.md), [ADR-042](docs/adr/ADR-042-console-manage-pages.md)). Screenshots use invented listings.

**Home.** What the checks held back this week, what needs attention, and the data the checks ran on.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/console/home-week-dark.png">
  <img src="docs/images/console/home-week-light.png" alt="The console home page: four figures for the week, the results that need attention with a red diamond on a problem, and the data the checks ran on.">
</picture>

**Bulk check.** Paste rows from a Sheet or upload a file; every row has its SKU, a shortened title, a status and its main finding.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/console/bulk-result-dark.png">
  <img src="docs/images/console/bulk-result-light.png" alt="The bulk check result: summary pills, filters and a table with one row for each pasted line.">
</picture>

**A row opened.** The listing as it was checked, with the words a finding points at marked, and a card for each finding with its rule, evidence, suggestion and source.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/console/bulk-detail-dark.png">
  <img src="docs/images/console/bulk-detail-light.png" alt="The detail of a bulk row: the listing with highlighted words on the left and the finding cards on the right.">
</picture>

**Periodic re-audit.** Upload the file of the listings on sale again each time the trademark catalog changes; new risks come before the known ones.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/console/reaudit-result-dark.png">
  <img src="docs/images/console/reaudit-result-light.png" alt="The re-audit result: the facts of the run, the counts of new and known risks and the button that exports the list to fix.">
</picture>

### Listing workspace

The screens use fictional listing and trademark data, made by the [synthetic dataset](docs/workspace.md#10-chụp-lại-ảnh) of the workspace tests.

**Listing workspace.** Filter stored listings by seller account, marketplace, owner, listing status or audit status; every row says whether it is a draft or ready to export and how the background audit saw it.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/console/workspace-list-dark.png">
  <img src="docs/images/console/workspace-list-light.png" alt="Listing workspace with filters above a table of stored listings from seller accounts, with parents and children, owners, Draft and Ready to export statuses, and audit badges Clean, Warning, Error, New risk and Not fully checked.">
</picture>

**Open a listing.** The audited content marks the matching words, and the focused tooltip and findings table explain why they were flagged.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/console/workspace-detail-dark.png">
  <img src="docs/images/console/workspace-detail-light.png" alt="Listing detail with the watchlist word marked in the audited title, an open New risk tooltip showing level, source and mark, and a table of findings.">
</picture>

**Edit in the workspace.** Columns are edited as the template has them, with counters taken from the running ruleset (here a title of 96 characters against a limit of 75), and the content as checked below, with the catalog mark underlined in red.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/console/workspace-editor-dark.png">
  <img src="docs/images/console/workspace-editor-light.png" alt="The editor of a mug listing: a title counter that says 96 of 75 characters and is over the limit, bullet points and search terms with their counters, and below the form the content as checked with the first word of the title marked as a high risk.">
</picture>

**One page for a listing (ADR-068, behind `LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED`).** Read and edit in one place: the form on the left, the gate and the findings on the right. "Test" checks the text that is typed without saving it (the panel says so and writes nothing), a finding scrolls to its words, and a finding of the saved text takes "correct", "false positive" or "not useful", which counts in the project's rule profile.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/console/workspace-listing-dark.png">
  <img src="docs/images/console/workspace-listing-light.png" alt="The page of a listing: SKU, project, account, brand and status, the form of the template columns with a title typed with a watchlist word, and on the right the gate saying what holds the listing back and the findings of the unsaved text with a high risk on the title and a link to its field.">
</picture>

**Compare a clone with its original.** A clone shows which columns are still exactly the original's and warns when its title is the same, a check of the workspace and not a marketplace rule.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/console/workspace-compare-dark.png">
  <img src="docs/images/console/workspace-compare-light.png" alt="The editor of a clone with a banner naming the original listing, a warning that the title is exactly the same as the original, and a Not edited yet flag on each column that still equals the original.">
</picture>

**Ready to export.** Only drafts move; the page lists each selected listing with what holds it back, and an administrator can open a block with a written reason.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/console/workspace-status-dark.png">
  <img src="docs/images/console/workspace-status-light.png" alt="The ready to export page listing four drafts: one with no block, one with an error, one with an error and a high trademark risk, and one not fully checked, with the administrator option to open the block and a reason box.">
</picture>

**Background audit.** Follow progress by seller account, see why each audit ran and choose whether to receive e-mail alerts.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/console/workspace-audit-dark.png">
  <img src="docs/images/console/workspace-audit-light.png" alt="Background audit with counts of listings by state, progress by seller account, the history of audits and their reasons, and a personal e-mail alerts checkbox.">
</picture>

See the [workspace guide](docs/workspace.md) for the sheet confirmation, the import preview and conflicts, cloning and history.

History, the watchlist, statistics, the report and API keys are on the same system: [the project guide](docs/overview.md) says what each page does.

## Use it from AI agents

![A user asks an AI agent to use a planned Agent Skill and the MCP server, which checks listings without editing or publishing; its exact nine tools call the Java client SDK and Listing Guard API, while compatibility and evaluation support blocks are shown below.](docs/images/agent-integration.svg)

Build the MCP jar and configure a client key and API URL. STDIO is the default transport; its HTTP transport has no authentication and must stay on loopback or a private network.

```bash
./mvnw -B -pl mcp-server -am package
export LISTING_GUARD_MCP_API_KEY='<client-key>'
export LISTING_GUARD_MCP_BASE_URL='https://listing-api.example.com'
java -jar mcp-server/target/listing-guard-mcp.jar
```

The nine tools are `check_listing`, `check_trademark`, `check_variations`, `check_listing_edit`, `screen_personalization`, `get_limits`, `get_usage`, `get_capabilities` and `get_watchlist`. Listing access is read-only: check calls can store API results and may use quota, but no tool edits or publishes a listing. Successful API responses are passed through unchanged; the model does not decide what a finding means. See the [MCP guide](docs/mcp.md).

## Ecosystem

- [REST API](docs/integration-guide.md) for marketplace integrations and seller tools.
- [Chrome extension](https://github.com/thanhdatpb/Listing-Guard-extension) for Etsy editor checks and manual Etsy/Amazon input.
- [MCP server](docs/mcp.md) for Claude Code, Claude Desktop and other MCP clients.
- [Java client SDK](client/README.md) for Java backends.
- [`batch-check`](docs/batch-check.md) for CSV or Amazon flat-file reports.
- [Console bulk check](docs/bulk-check.md) to paste rows from a Google Sheet (or upload a CSV) and copy the results back; a content scope checks only the columns the Sheet has, so a Sheet without a category column is not all red ([ADR-052](docs/adr/ADR-052-content-scope-for-sheet-checks.md)).
- [Seller pilot guide](docs/pilot-seller-guide.md) for the Vietnamese Sheet-to-recheck workflow and pilot reports, and the [pilot setup checklist](docs/pilot-setup-checklist.md) for the lead: `account import`, a watchlist template and the readiness page ([ADR-053](docs/adr/ADR-053-pilot-onboarding-kit.md)).
- [Periodic re-audit](docs/reaudit.md): upload the listings you have on sale and see which trademark risks are new since your last audit, which listings changed, and a CSV of what to fix ([ADR-035](docs/adr/ADR-035-periodic-reaudit.md)).
- [Free-tier LLM providers and a trademark context judge](docs/llm.md) (off by default): Groq, Cloudflare Workers AI and Gemini, so a colour name such as "Dodger blue" is shown as a likely descriptive word instead of a brand; the rules stay in charge ([ADR-036](docs/adr/ADR-036-free-tier-llm-providers-and-trademark-context-judge.md)).
- [Finding feedback and the weekly home page](docs/feedback.md): mark each finding Correct, False positive or Not useful, and show the week's value and false-positive rates ([ADR-034](docs/adr/ADR-034-finding-feedback-and-value-dashboard.md)).
- [`backtest`](docs/backtest.md) to measure the checks on past claims and takedowns, with a one-page summary for a manager; a labelled sample set gates rule precision in CI ([ADR-032](docs/adr/ADR-032-value-backtest-and-labeled-evaluation.md)).
- The optional web console speaks English and Vietnamese (`LISTING_GUARD_CONSOLE_DEFAULT_LOCALE`, [ADR-028](docs/adr/ADR-028-console-localization.md)) and follows the Listing Guard visual identity in light and dark ([ADR-040](docs/adr/ADR-040-console-visual-identity-and-design-system.md), [design pack](docs/design/README.md)); the API does not change.

## Quickstart with Docker

Requirements: Java 21 for the build, Docker for PostgreSQL and the API. The API starts without a model or external API key.

```bash
docker compose up --build -d
docker compose run --rm admin client create demo-client
docker compose run --rm admin key create demo-client --label="first key" # copy the one-time key
curl -X POST http://localhost:8080/api/v1/checks -H 'X-API-Key: <client-key>' -H 'Content-Type: application/json' -d '{"marketplace":"ETSY","listing":{"title":"Handmade Mug","description":"A ceramic mug.","tags":["mug","Mug","gift_idea"],"price":{"amount":1999,"divisor":100,"currency_code":"USD"},"taxonomy_path":["Home & Living","Mugs"]}}'
curl -X POST http://localhost:8080/api/v1/trademark-checks -H 'X-API-Key: <client-key>' -H 'Content-Type: application/json' -d '{"marketplace":"ETSY","listing":{"title":"Handmade Mug","description":"A ceramic mug.","tags":["mug","Mug","gift_idea"],"price":{"amount":1999,"divisor":100,"currency_code":"USD"},"taxonomy_path":["Home & Living","Mugs"]}}'
```

The second request needs an operator configured catalog; without one it returns `503 trademark-not-configured`. Without a USPTO key, `hf-convert` builds a real catalog file from the public Hugging Face rebuild of the USPTO data, for `trademark-import` to load ([steps](docs/trademark-catalog.md#hugging-face-source-hf-convert), [ADR-030](docs/adr/ADR-030-hugging-face-uspto-parquet-source.md)). See the [integration guide](docs/integration-guide.md) for request formats, error handling and API key management.

## Deploy

See [Oracle A1 behind Cloudflare Tunnel](docs/deploy-oracle.md) for production setup, Access, backups, upgrades and health checks. General production settings are in [deployment](docs/deployment.md). Before the first deployment read [deploy readiness](docs/deploy-readiness.md): what is on or off by default, the environment variables, the resource budget, a security checklist, a smoke test and the manual steps in order. The release notes of the version to deploy are in [docs/releases](docs/releases/v0.11.0.md).

## Roadmap

- Decide a generic and short word policy for a real catalog: on the Hugging Face catalog all 20 sample listings came back `HIGH` ([measurement](docs/deploy-readiness.md#the-catalog-measured-on-the-real-hugging-face-build)), then run `backtest` on a labelled file.
- Run the smoke test on the Oracle A1 (ARM64 hardware) and measure a trademark check there.
- Verify the USPTO conversion and run the trademark evaluation on real data ([ADR-009](docs/adr/ADR-009-trademark-risk-scanner.md)).
- Verify the TSDR status check against the real TSDR once a key exists, and decide how its dead-mark report feeds the next catalog sync ([ADR-009](docs/adr/ADR-009-trademark-risk-scanner.md#tsdr-status-check-job-tsdr-status)).
- Review official image thresholds and build bounded image decoding and upload staging ([ADR-008](docs/adr/ADR-008-image-compliance-checker.md)).
- Evaluate retrieval, then implement the optional policy analyzer and real LLM adapter ([ADR-011](docs/adr/ADR-011-policy-grounded-analyzer.md)).
- Continue contract compatibility and Java SDK evolution ([ADR-022](docs/adr/ADR-022-api-contract-and-compatibility.md), [ADR-023](docs/adr/ADR-023-java-client-sdk.md)).
- Review variation sources and real workshop print profiles ([ADR-015](docs/adr/ADR-015-variation-checks.md), [ADR-016](docs/adr/ADR-016-personalization-screening.md)).
- Verify listing workspace templates against real Amazon templates (.xlsm/.txt); editor, cloning and export by account template.
- Let `WorkspaceExports.preview` take the listings, audits and gate that the family export plan already read, so the export dialog costs fewer than its 17 statements ([ADR-070](docs/adr/ADR-070-family-sku-patterns-added-variations-and-export.md)).

See the [detailed status and project guide](docs/overview.md) for implemented behavior and remaining work.

## Documentation

- [Detailed project guide](docs/overview.md)
- [Rulesets and sourcing](docs/rulesets.md)
- [Trademark catalog and USPTO data](docs/trademark-catalog.md)
- [Policy corpus and retrieval](docs/policy-corpus.md)
- [Policy change monitor](docs/policy-monitor.md)
- [Input schema](docs/input-schema.md)
- [Listing health report and batch check](docs/batch-check.md)
- [Listing workspace](docs/workspace.md)
- [MCP server](docs/mcp.md)
- [Integration guide](docs/integration-guide.md)
- [Deployment](docs/deployment.md)
- [Oracle A1 deployment](docs/deploy-oracle.md)
- [VPS deployment (Ubuntu 24.04 amd64, Vietnamese)](docs/deploy-vps.md)
- [Deploy readiness](docs/deploy-readiness.md)
- [Architecture decisions](docs/adr/)
- [Release notes](docs/releases/v0.11.0.md)

## License

MIT © 2026 Thanh Dat Tran. See [LICENSE](LICENSE).
