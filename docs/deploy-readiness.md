# Deploy readiness

The pre-deploy review of the first production deployment on one Oracle Cloud Always Free A1 VM behind Cloudflare Tunnel
([ADR-019](adr/ADR-019-oracle-a1-cloudflare-tunnel.md), runbook [deploy-oracle.md](deploy-oracle.md)), with release steps for v0.11.0. First written for the
release that became v0.8.0 on 2026-11-13 and brought up to date for **v0.9.0** on 2026-11-18 (the checks made for v0.9.0, with their
results, are in [section 8](#8-v090-pre-release-checks-and-results); sections 1 to 7 keep the review of 2026-11-13 where it still
holds). It adds no feature. It says what is on and what is not, which variables decide it, whether the VM is big
enough, what to check before the address is public, how to smoke-test the deployment, and which steps only you can do, in order.

## Decisions of the maintainer

Made on 2026-11-13 and recorded in [ADR-019](adr/ADR-019-oracle-a1-cloudflare-tunnel.md); this page follows them: a **personal** Oracle account, region **Tokyo**, **Always Free** (Pay As You Go is optional), a **1 USD** budget alert,
a VM of **2 OCPUs and 12 GB**, a reserved public IP **not required**, the **GHCR package public**, and Cloudflare Access only in
front of **`/console/*`** (for now the maintainer's e-mail address alone) **and `/health`**. **`/api/v1/*` has no Access
application: the client's API key and the per-client rate limit protect it**, because the MCP server sends only `X-API-Key` and
could not call a path that Access protects. The price of that choice is in [section 7](#7-open-items): a request without a valid
key is answered `401` but is not rate limited by the application.

## What was checked, and what was not

Checked in this review, on the code of this branch:

- **The release image builds.** `docker build` of the `Dockerfile` **failed on `main`**: the `api` module depends on
  `listing-input-adapters` (ADR-025) and the root `pom.xml` lists it as a module, but the `Dockerfile` did not copy it, so Maven
  stopped with a `ProjectBuildingException` before it compiled anything. **A release tag pushed from `main` as it was would not
  have produced an image.** Fixed here (one `COPY` line); the image then built (693 MB) and started.
- **A smoke test against the production Compose file.** The image was run with `docker-compose.prod.yml` (profile `prod`, so
  `SPRING_PROFILES_ACTIVE=prod`) on a local Docker, with a throwaway `.env` outside the repository: start-up and the 35
  migrations (about 13 s), the admin job, every request of [Smoke test](#5-smoke-test-after-deploy), the log, the published
  ports, memory at rest and the JVM flags.
- **A backup and restore rehearsal with the real scripts** (`deploy/oracle/backup.sh`, `restore.sh --yes`) on that throwaway
  database: the dump was written, the restore ran, the API came back and the clients, the stored check and all migrations were
  intact (done before `main` added V35, so on 34 migrations; the smoke test above was repeated on 35).
- **The console refuses to start misconfigured**: with `LISTING_GUARD_CONSOLE_ENABLED=true` and nothing else the API stops with
  `listing-guard.console.base-url must be an absolute http(s) URL ...`.
- **The Access sign-in settings reach the container** (after merging ADR-027 from `main`): with only `LISTING_GUARD_CONSOLE_ENABLED=true`,  `..._BASE_URL`, `..._AUTH_MODE=CLOUDFLARE_ACCESS`, `..._ACCESS_TEAM_DOMAIN`, `..._ACCESS_AUD` and `..._ACCESS_ALLOWED_EMAILS` in the  `.env` and **no SMTP setting** the API started and `GET /login` offered the Cloudflare Access sign-in; `GET /console/` with no  assertion, with an unsigned `Cf-Access-Authenticated-User-Email` header, and with a garbage `Cf-Access-Jwt-Assertion` was redirected  to `/login?access=denied`; and the default `MAGIC_LINK` mode with the console enabled and no SMTP still refused to start. A real  Cloudflare team and a signed assertion were not tried here.
- **Jobs run under the new memory caps**: `admin`, `health-report` and `policy-diff` (which then stopped, as it should, for want
  of saved policy files).
- `./mvnw -B verify` (all modules, with PostgreSQL in Testcontainers) passes.
- **CI now builds the image** (an `image` job of `ci.yml`: `docker build`, `linux/amd64`, nothing pushed, on every pull request
  and on `main`), so this class of error is caught before a release.
- **The tunnel connector tag.** `cloudflared` is pinned to `2026.11.0`: the latest stable (not pre-release) release of
  `cloudflare/cloudflared` on 2026-11-13 (GitHub Releases, published 2026-11-12), and `docker manifest inspect` lists
  `linux/amd64` and `linux/arm64` for it. It is a day old; the previous stable release is `2026.10.7`.

**Not checked, and no claim is made:** the API on **ARM64 hardware** (the `linux/arm64` image is built by the release workflow with
QEMU and scanned only as amd64; the v0.8.0 notes, which absorb v0.7.0's, say the same); anything on **Oracle or Cloudflare** (Access policies, the tunnel, the
service token behaviours that Cloudflare's pages do not state); a **real SMTP server or a browser** on the console; a **load test**;
**R2**; the real **USPTO** data, ODP and TSDR; the Chrome extension, which is another repository. The memory and disk figures below
are from an idle, empty database on amd64 and are **not** a sizing result.

## 1. What is on, off or unusable at a default deployment

A default deployment is `docker-compose.prod.yml` (+ the Cloudflare override) with the sample `.env`: no catalog, no console, no
plans. **Value**: *real* = the answer can be used as is, within the source status its rules declare; *placeholder* = it runs, but
its numbers are invented or unverified; *not usable yet* = it cannot give a useful answer in this deployment.

### HTTP endpoints of the API

Everything but `/health` needs `X-API-Key` (ADR-007). `/api/v1/*` is **not** behind Cloudflare Access in this deployment: the key
and the per-client rate limit are its only protection ([the decision](#decisions-of-the-maintainer)).

| Endpoint | Default | Controlled by | Depends on | Value |
|---|---|---|---|---|
| `GET /health` | on | none | the database | real (`200 {"status":"UP"}` or `503 DOWN`) |
| `POST /api/v1/checks`, `GET /api/v1/checks/{id}` | on | `LISTING_GUARD_FIXES_ENABLED` adds fixes and readiness (off); `LISTING_GUARD_PLANS_ENABLED` adds plans and quota (off) | an API key | real: Etsy rules are mostly `verified` or `secondary`; Amazon rules are WARNING only, `secondary` or `unverified` ([rulesets.md](rulesets.md)) |
| `POST /api/v1/trademark-checks`, `GET .../{id}` | route on, **answers `503 trademark-not-configured`** | `TRADEMARK_CATALOG_VERSION` or `TRADEMARK_FOLLOW_ACTIVATION=true`; `TSDR_FINDING_STATUS_ENABLED` (off) | **a catalog**: `trademark-import` or `uspto-sync`, with data you supply | Needs an imported compatible catalog. The real owner-based build and its 47-probe gate are unmeasured. The DEMO catalog is for tests only. |
| `POST /api/v1/variation-checks`, `GET .../{id}` | on | none | an API key | real as hints: no rule is `verified`, so no finding is ERROR |
| `POST /api/v1/personalization-screenings`, `GET .../{id}` | on | none | an API key; a catalog for its trademark part | placeholder: the shipped print profiles are invented; without a catalog the character rules run and the result is `INCOMPLETE` (not stored for reuse, not charged) |
| `POST /api/v1/image-checks`, `GET .../{id}` | **off** (`503 image-checks-not-configured`) | `LISTING_GUARD_IMAGE_ENABLED` (forwarded by production Compose) | an API key | **not usable yet**: every marketplace threshold is null, so every check is `INCOMPLETE`; the bounded decoder and upload staging of ADR-008 are not built, so it must not be enabled for a caller you do not trust |
| `POST /api/v1/listing-edits` | on | none | an API key; a catalog for the trademark part (or a watchlist entry) | real as far as the packs it runs: listing rules, trademark (an `INCOMPLETE` answer instead of `503` for a client with a watchlist entry), optional variation; the comparison text is not stored |
| `GET`, `PUT /api/v1/trademark-watchlist` | on | none | an API key | real: the client's own data; works with no catalog (the check is then `INCOMPLETE`) |
| `POST /api/v1/feedback`, `GET /api/v1/feedback/stats` | on | none | an API key | real: what reviewers reported, not a measured precision |
| `GET /api/v1/usage` | on | none | an API key | real (costs no unit) |
| `GET /api/v1/rulesets/{marketplace}/limits` | on | none | an API key | real (read only) |
| `GET /api/v1/capabilities` | on | none | an API key | real: says which packs are available and the catalog state |
| `GET /api/v1/input-adapters` | on | none | an API key | real (format metadata; the Shopify adapter is experimental) |
| `GET /api/v1/reports/summary` | on | `listing-guard.reports.*` (not passed by Compose) | an API key | real (counts only, never listing text) |
| `GET /v3/api-docs` | on, **needs an API key** | `springdoc.api-docs.enabled` (not passed by Compose) | an API key | real; the start-up logs a springdoc warning that it is enabled |
| `GET /swagger-ui.html` | **off** | `LISTING_GUARD_SWAGGER_UI`, forced `"false"` by `docker-compose.prod.yml`; the API refuses to start with `true` under `prod` | none | development only |
| `GET /policies/search` | **off** (`404`) | `LISTING_GUARD_POLICIES_SEARCHENDPOINT_ENABLED`, forced `"false"` in prod | an embedding provider | debug view, never for production |
| `POST /api/v1/policy-checks` | **Off by default** | API key, Etsy corpus and approved retention when enabled | Configurable | Review verified citations. Real provider evaluation is pending. |

### Console pages (the optional Thymeleaf console, ADR-014)

All of them are **off** (`LISTING_GUARD_CONSOLE_ENABLED=false`): the routes do not exist, and `/console` or `/login` answer the
API's `401` "X-API-Key header is missing". Enabling needs `LISTING_GUARD_CONSOLE_BASE_URL` (a fixed `https` origin) and one of two
sign-in modes (`LISTING_GUARD_CONSOLE_AUTH_MODE`, ADR-027): **`MAGIC_LINK`** (the default) needs `LISTING_GUARD_CONSOLE_MAIL_FROM` and
`SPRING_MAIL_HOST` (and credentials for an authenticating provider); **`CLOUDFLARE_ACCESS`** needs no SMTP but the team domain, the
Access application's AUD tag and an e-mail or domain allow-list (`LISTING_GUARD_CONSOLE_ACCESS_*`); `BOTH` needs both. The API
refuses to start without what the chosen mode needs. For a console used by the maintainer alone, `CLOUDFLARE_ACCESS` with
`LISTING_GUARD_CONSOLE_ACCESS_ALLOWED_EMAILS` set to the same address as the Access policy is the smaller setup (no mail provider);
the decision does not choose a mode, so the default stays `MAGIC_LINK`. Cloudflare Access protects `/console/*` only: `/login`,
`/login/verify`, `/logout` and `/console` (which redirects to `/console/`) are not under that path (see
[deploy-oracle.md](deploy-oracle.md#console-people)); in `CLOUDFLARE_ACCESS` mode the magic-link pages are not offered.
**Value: real, but verified only by integration tests** (the mail sender is replaced and the Access assertions are signed with
generated keys), not with a real SMTP server, a real Cloudflare team or a browser. This review checked only that the settings of
the Access mode reach the container ([section 2](#2-environment-variables)).

| Page | What it does |
|---|---|
| `GET /login`, `POST /login`, `GET /login/verify`, `POST /login/verify`, `/logout` | magic-link sign-in (5 per e-mail and 30 per remote IP per 15 minutes; see [the remote IP issue](#7-open-items)) |
| `GET /console` | home: the week in figures, what needs attention, the data the checks ran on |
| `GET /console/check`, `POST /console/check`, `POST /console/check/apply` | the Check listing editor and edit mode (verified fixes, readiness, trademark panel, before and after; costs quota like the API); the *Gợi ý sửa* button only with the LLM rewrite on |
| `GET /console/bulk` and its `POST` paths | the bulk check: paste from a Sheet or upload (`LISTING_GUARD_CONSOLE_BULK_MAX_ROWS` 200, `..._MAX_BYTES` 1MB, `..._DEFAULT_SCOPE` empty: content under the pilot profile, full otherwise; ADR-052) |
| `GET /console/history` | the client's retained check results, with filters |
| `GET /console/reaudit` | the periodic re-audit of the listings on sale |
| `GET /console/watchlist` | the client's own watchlist; only an `ADMIN` account changes it |
| `GET /console/stats` | verdicts per rule and per reviewer (feedback) |
| `GET /console/api-keys`, `POST /console/api-keys`, `GET\|POST /console/api-keys/{id}/revoke` | list, create and revoke the account's keys (`LISTING_GUARD_CONSOLE_MAX_ACTIVE_KEYS`, 5) |
| `GET /console/report` | the listing health report of the account's client |
| `/console/*.css`, `/console/*.js` | static files behind the sign-in |
| `GET /brand/**` | the product's own tokens, fonts, logos and base sheet: **public, no sign-in and no key**, no data of a client; cached for a year |

### Jobs (one-shot containers, never part of the API)

Run with `docker compose -f docker-compose.prod.yml --profile prod --profile <profile> run --rm <service> ...`.

| Job (service / profile) | At a default deploy | Controlled by | Depends on | Value |
|---|---|---|---|---|
| `admin` / `admin` | on demand | none | the database | real: `client create\|list`, `key create\|revoke\|names-caller`, `plan set`, `catalog list\|activate\|rollback`, `review stats` |
| `health-report` / `tools` | **weekly, Monday 03:00 UTC, in the sample crontab** | `TRADEMARK_CATALOG_VERSION` (to name the catalog) | the database; `health-report/out` writable by uid 10001 | real (run in this review) |
| `batch-check` / `tools` | on demand | `LISTING_GUARD_PLANS_ENABLED`, `LISTING_GUARD_FIXES_ENABLED` (same as the API) | a CSV and a mapping you supply | real |
| `trademark-import` / `tools` | on demand | `catalogs/manifest.yaml` | files you supply and whose terms you checked | mechanics real; **no data ships** |
| `uspto-convert` / `tools` | on demand | `USPTO_*` | USPTO daily XML you download | **unverified against real data** |
| `hf-convert` / `tools` (ADR-030) | on demand; **built from the checkout** (`--build`, Dockerfile target `hf-convert`), no release image | `HF_CONVERT_*`, `HF_FILTERS`; network off (`HF_CONVERT_ALLOW_NETWORK`) | the Hugging Face Parquet files you download into `catalogs/raw/hf/`; no database | real: run on the build of 2026-10-31 (1,224,122 marks, `COMPLETE`); the source is a third-party rebuild whose terms you check |
| `uspto-sync` / `uspto-sync` | on demand; cron line **commented** | `USPTO_SYNC_DOWNLOAD_ENABLED` (off), `LISTING_GUARD_USPTO_ODP_API_KEY`, `USPTO_SYNC_LICENSE` (required) | USPTO files; for the download an ODP key | offline mode only; the ODP download is **unverified**, no key yet |
| `tsdr-status` / `tsdr-status` | on demand; cron line **commented** | `TSDR_DOWNLOAD_ENABLED` (off), `LISTING_GUARD_TSDR_API_KEY` | a served catalog; for calls a TSDR key | offline mode only; key header and field names **unverified**, no key yet |
| `logo-gallery` / `logo-gallery` | on demand | `--live` on the command line, with `TSDR_DOWNLOAD_ENABLED` and `LISTING_GUARD_TSDR_API_KEY`; without `--live` no network | the AI sidecar; `catalogs/raw/logos/logos.csv` and pictures | type and size of the drawing the USPTO answers are **unverified** |
| `policy-diff` / `policy-diff` | on demand; cron line **commented** | `POLICY_MONITOR_*` | policy files you saved under `policies/raw/` | real mechanics; needs your files |
| `backtest` / `tools` (ADR-032) | on demand | `TRADEMARK_CATALOG_VERSION` or `TRADEMARK_FOLLOW_ACTIVATION`; `LISTING_GUARD_LLM_*` for `--llm-judge` | a labelled CSV you supply, copied to `eval/backtest/input/` for the run only; the database | mechanics real; **never run on a real labelled file** |
| `deploy/oracle/backup.sh` | **daily 02:15 and weekly Sunday 02:45 UTC, in the sample crontab** | `BACKUP_*` | optional R2 and the AWS CLI | real (rehearsed here on a throwaway database) |
| `deploy/oracle/restore.sh` | on demand | `COMPOSE_FILE` | a dump | real (rehearsed here) |
| `ingest`, `eval-retrieval`, `ollama` | **not in the production Compose file** | development only | an embedding provider | not for this deployment |

### Clients and integrations

| Client | State | Notes |
|---|---|---|
| Cloudflare Tunnel (`cloudflared`) | optional override file, needs `TUNNEL_TOKEN` | image tag **`2026.11.0`** is pinned (latest stable on 2026-11-13); check the releases page before each deployment ([deploy-oracle.md](deploy-oracle.md#update-cloudflared)) |
| Java SDK `listing-guard-client` | published to GitHub Packages by the release workflow on a `v*.*.*` tag | reading needs a token with `read:packages`; it can send Access service-token headers, which this deployment does not need |
| MCP server (`mcp-server`, 9 tools) | a jar you build or attach to the release; STDIO by default | **sends only `X-API-Key`**, which is why `/api/v1/*` has no Access application: it reaches the API with the key alone |
| Official agent skill (`skills/listing-guard`) | in the repository | needs the MCP server |
| Chrome extension | another repository | **not reviewed here**; with no Access on `/api/v1/*` it needs only an API key (how the extension keeps that key is its own matter) |

## 2. Environment variables

`deploy/env.prod.example` is the template of `/opt/listing-guard/.env` (`chmod 600`). Compose fails at once when a required
variable is missing (`:?`). Defaults below are the ones in `docker-compose.prod.yml`.

### Required

| Variable | Notes |
|---|---|
| `LISTING_GUARD_VERSION` | a published image tag **without** `v`: `0.11.0` for this release, never `latest`; use no tag through `0.5.0` (amd64 only) |
| `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | strong, unique; the password is a secret |
| `API_PORT` | an unused port, bound to `127.0.0.1` only |
| `TUNNEL_TOKEN` | **required with `docker-compose.prod.cloudflared.yml`**; a secret |
| `COMPOSE_FILE` | not required by Compose, but **required in practice**: without it `docker compose --profile prod up -d` starts the API and PostgreSQL but **not the tunnel**. Set `docker-compose.prod.yml:docker-compose.prod.cloudflared.yml` (the backup and restore scripts read it too) |

### Optional, with their defaults

| Group | Variables |
|---|---|
| Resources | `API_MEM_LIMIT` 2g, `JAVA_TOOL_OPTIONS` `-XX:MaxRAMPercentage=75.0`, `POSTGRES_MEM_LIMIT` 4g, `POSTGRES_SHARED_BUFFERS` 2GB, `POSTGRES_WORK_MEM` 16MB, `POSTGRES_MAX_CONNECTIONS` 50; jobs: `JOB_MEM_LIMIT` 1g, `JOB_JAVA_TOOL_OPTIONS` 70 %, `USPTO_CONVERT_MEM_LIMIT` 3g, `USPTO_SYNC_MEM_LIMIT` 3g, `TSDR_STATUS_MEM_LIMIT` 1g, and a `*_JAVA_TOOL_OPTIONS` for convert, sync and tsdr; `hf-convert`: `HF_CONVERT_MEM_LIMIT` 3g, `HF_CONVERT_MEMORY_LIMIT` 2GB (DuckDB), `HF_CONVERT_THREADS` 2, `HF_CONVERT_JAVA_TOOL_OPTIONS` `-Xmx512m` |
| Backups (read by the scripts from `.env`, not by Compose) | `BACKUP_RETENTION_COUNT` 14; with R2: `BACKUP_S3_BUCKET`, `BACKUP_S3_ENDPOINT`, `BACKUP_S3_REGION`, `BACKUP_S3_ACCESS_KEY_ID`, `BACKUP_S3_SECRET_ACCESS_KEY` (secrets), `BACKUP_S3_PREFIX`, `BACKUP_S3_SESSION_TOKEN`; the Sunday cron line sets `BACKUP_S3_TIER=weekly` itself |
| Trademark | `LISTING_GUARD_TRADEMARK_RULESET` (`classpath:rulesets/trademark-risk-2026-11b.yaml`), `TRADEMARK_CATALOG_VERSION` (empty), `TRADEMARK_FOLLOW_ACTIVATION` false (the two exclude each other), `USPTO_SYNC_LICENSE` (required before `uspto-sync` runs), `USPTO_SYNC_KEEP_VERSIONS` 3, `USPTO_SYNC_DOWNLOAD_ENABLED` false, `LISTING_GUARD_USPTO_ODP_API_KEY` (secret), `USPTO_MAX_DISTINCT_SERIALS`, `USPTO_FILTERS`, `USPTO_STRICT`, `USPTO_ALLOW_OTHER_VERSION`, `USPTO_SYNC_WARN_FREE_GB` 30, `USPTO_SYNC_MIN_FREE_GB` 15, `USPTO_SYNC_LOG_RETENTION` 30 |
| Noise reduction (ADR-082; off) | `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_ENABLED` false. On serves `trademark-risk-2026-12k` and needs the word list loaded first, or the API does not start; `LISTING_GUARD_TRADEMARK_NOISE_REDUCTION_RULESET` names another version (`classpath:rulesets/trademark-risk-2026-12j.yaml` has no rules of ADR-138 and ADR-139 for famous names and fewer findings, `...-12i.yaml` no classes of an Etsy category, `...-12h.yaml` gives every live mark its level whatever its words, `...-12g.yaml` also reads no cue across the listing, `...-12f.yaml` has no slogans and nicknames, `...-12e.yaml` no well-known names, `...-12c.yaml` is the one before ADR-114) ([steps and measurement](trademark-noise-reduction.md)) |
| TSDR | `TSDR_DOWNLOAD_ENABLED` false, `LISTING_GUARD_TSDR_API_KEY` (secret), `TSDR_MAX_MARKS` 100, `TSDR_UNMATCHED_PER_RUN` 0, `TSDR_RECHECK_INTERVAL` 30d, `TSDR_FINDING_STATUS_ENABLED` false, `TSDR_STATUS_LOG_RETENTION` 30 |
| Console | `LISTING_GUARD_CONSOLE_ENABLED` false, `LISTING_GUARD_CONSOLE_BASE_URL`, `LISTING_GUARD_CONSOLE_AUTH_MODE` MAGIC_LINK (or CLOUDFLARE_ACCESS, BOTH), `LISTING_GUARD_CONSOLE_ACCESS_TEAM_DOMAIN`, `..._ACCESS_AUD`, `..._ACCESS_CERTS_URL`, `..._ACCESS_CERT_CACHE_TTL` 1h, `..._ACCESS_ALLOWED_DOMAINS`, `..._ACCESS_ALLOWED_EMAILS`, `..._ACCESS_AUTO_CREATE` false, `..._ACCESS_DEFAULT_CLIENT_NAME` (the Access settings only for CLOUDFLARE_ACCESS or BOTH), `LISTING_GUARD_CONSOLE_MAIL_FROM`, `LISTING_GUARD_CONSOLE_MAX_ACTIVE_KEYS` 5, `SPRING_MAIL_HOST` (the mail settings only for MAGIC_LINK or BOTH), `SPRING_MAIL_PORT` 587, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` (secret), `SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH` true, `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE` true. The cookie is always Secure (`LISTING_GUARD_CONSOLE_COOKIE_SECURE` is fixed to `"true"`) |
| Features | `LISTING_GUARD_PLANS_ENABLED` false, `LISTING_GUARD_FIXES_ENABLED` false |
| Sponsored Products bulksheets (ADR-097; off) | `LISTING_GUARD_ADS_SP_ENABLED=false`; needs workspace and phrase screening for keyword export. The internal endpoints also need app nav, Console workspace mode and projects. Admins configure naming, marketplace limits and `ads-export` roles per account; see [ads bulk files](ads.md). Upload and row bounds reuse workspace limits. |
| Sponsored Brands and Display bulksheets (ADR-102; off, layouts unverified) | `LISTING_GUARD_ADS_SB_ENABLED=false`, `LISTING_GUARD_ADS_SD_ENABLED=false`; same prerequisites. Each account uploads its own template per ad product and sets that product's limits before a file can be exported. |
| Listing workspace (ADR-059, `docs/workspace.md`; off) | `LISTING_GUARD_WORKSPACE_ENABLED` false (needs the Console), `LISTING_GUARD_WORKSPACE_MEMBER_EDIT_SCOPE` own (or all), `LISTING_GUARD_WORKSPACE_MAX_TEMPLATE_BYTES` 10MB, `LISTING_GUARD_WORKSPACE_IMPORT_MAX_BYTES` 20MB, `LISTING_GUARD_WORKSPACE_IMPORT_MAX_ROWS` 10000, `LISTING_GUARD_WORKSPACE_HISTORY_KEEP` 20, `LISTING_GUARD_WORKSPACE_HISTORY_KEEP_DAYS` 14, and the upload limits `LISTING_GUARD_MULTIPART_MAX_FILE_SIZE` (10MB) and `LISTING_GUARD_MULTIPART_MAX_REQUEST_SIZE` (60MB), which must be raised (25MB and 60MB) before the workspace is switched on: the API refuses to start while an import may exceed them |

| Workspace background audit and e-mail alerts (ADR-061; off) | `LISTING_GUARD_WORKSPACE_AUDIT_ENABLED` false (needs the workspace and the Console), `_CONCURRENCY` 2, `_SCHEDULE_CRON` empty, `_KEEP_RUNS` 30, `LISTING_GUARD_WORKSPACE_ALERTS_EMAIL_ENABLED` false (needs SMTP settings), `_DAILY_CAP` 3 |
| Listing pictures (ADR-081; off) | `LISTING_GUARD_WORKSPACE_ASSETS_ENABLED` false (needs the workspace and the Console), `LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY` empty (`/data/assets`, the volume of both Compose files; also read by the `admin` job), `_MAX_PER_LISTING` 20. Not in `pg_dump`: `backup.sh` packs the folder next to each dump while the switch is true. `LISTING_GUARD_WORKSPACE_IMAGE_TEXT_COLUMNS` false: true reads two clear columns of text on a picture one after the other (ADR-114; pictures read from then on) |
| Objects and characters in pictures (ADR-112, ADR-117; off) | `LISTING_GUARD_WORKSPACE_DESIGN_OBJECTS_ENABLED` false (needs the pictures; the AI sidecar looks), `LISTING_GUARD_WORKSPACE_PICTURE_THRESHOLDS` empty (your own scores, a file under `operator/`; [how](design-check.md#objects-and-characters-drawn-in-the-picture)) |
| Gallery of logos (ADR-118; off) | `LISTING_GUARD_WORKSPACE_LOGO_GALLERY_ENABLED` false (needs the objects above and a gallery filled by the `logo-gallery` job; [how](logo-gallery.md)), `AI_SIDECAR_LOGO_GRID` `standard` (or `fine`: about four times as slow) |
| Designs that were taken down (ADR-119; off) | `LISTING_GUARD_WORKSPACE_TAKEDOWNS_ENABLED` false (needs the listing pictures, no AI sidecar; [how](taken-down-designs.md)), `LISTING_GUARD_WORKSPACE_TAKEDOWNS_NEAR_DISTANCE` 8 (0 to 20 of 64 bits) |
| Design check (ADR-111; off) | `LISTING_GUARD_WORKSPACE_DESIGN_CHECK_ENABLED` false. Needs the workspace with projects and the listing pictures above (the start-up stops without them); the text on a picture is read only with the AI sidecar. The checks and their pictures go with `workspace purge`, not yet with `workspace export` ([docs/design-check.md](design-check.md)) |
| Preview of a listing (ADR-121; off) | `LISTING_GUARD_WORKSPACE_LISTING_PREVIEW_ENABLED` false. Needs the page of a listing and the families; the pictures are drawn when the listing pictures above are on, and the marks when the background audit is. `scripts/vps/trademark-setup.sh preview on` turns on both without the AI sidecar. No other host, no volume and no job. A proxy that sets its own `Content-Security-Policy` or `X-Frame-Options` must not do so for `/app/preview-frame`, or the frame can stay empty |
| Copilot of a listing (ADR-149; off) | `LISTING_GUARD_WORKSPACE_COPILOT_ENABLED` false. Needs the app frame, the page of a listing and the families. Without a model it answers from the stored check. A model words explanations only for the companies in `LISTING_GUARD_LLM_CONTEXT_TENANTS` with a provider that allows listing text; other wording also needs `LISTING_GUARD_LLM_REWRITE_ENABLED`. Turn it on for a company only after the checks in [ADR-149](adr/ADR-149-read-only-listing-copilot.md) Reviewed knowledge beside an explanation and policy answers need `LISTING_GUARD_LLM_CONTEXT_KNOWLEDGE_READING_ENABLED` (no model call); ranking follows `LISTING_GUARD_POLICIES_KNOWLEDGE_RETRIEVAL`, `LEXICAL` by default, which needs no sidecar. Rollback: turn the Copilot flag off. |
| App frame (ADR-080; off) | `LISTING_GUARD_APP_NAV_ENABLED` false: the menu by role, the product name and `/app-api/me`; needs the Console, the workspace, the projects and `LISTING_GUARD_CONSOLE_MODE=workspace` |
| Seller pilot | `LISTING_GUARD_CONSOLE_PILOT` false, `LISTING_GUARD_CONSOLE_BULK_DEFAULT_SCOPE` empty (`content` in pilot, `full` otherwise), `LISTING_GUARD_CONSOLE_DEFAULT_LOCALE` en, `LISTING_GUARD_CONSOLE_POLICY_CHANGES_ENABLED` true, `LISTING_GUARD_CONSOLE_POD_ENABLED` true, `LISTING_GUARD_IMAGE_ENABLED` false. The [pilot sample](../deploy/env.pilot.example) pins image 0.11.0 and ruleset `trademark-risk-2026-12`, enables the pilot and restricts the experiment flags. |
| Experimental packs | `LISTING_GUARD_REVIEW_CASES_ENABLED`, `LISTING_GUARD_VERIFIED_CASES_ENABLED`, `LISTING_GUARD_ANALYZER_ENABLED` and `LISTING_GUARD_IMAGE_ENABLED` all false. The pilot sample also turns off Console Policy Changes and POD. |
| HF converter (job options) | `--distinctiveness=distinctiveness-2026-12`, `--wordlist` unset, `--owner-columns` uses the shipped schema. The job resolves no remote sources by default. See the [catalog activation runbook](catalog-activation-runbook.md). |
| Embeddings | `LISTING_GUARD_EMBEDDING_PROVIDER` none, `LISTING_GUARD_EMBEDDING_API_KEY` (secret; with provider `api` the API does not start while it is empty) |
| AI sidecar (ADR-081; off) | `LISTING_GUARD_AI_SIDECAR_BASE_URL` empty (with the `ai` profile: `http://ai-sidecar:8000`), `AI_SIDECAR_MEM_LIMIT` 3g, `AI_SIDECAR_THREADS` 2. amd64 only. The image is built on the host and is not published (measured in the section "AI sidecar" at the end) |
| Internal IP knowledge advisory | `LISTING_GUARD_LLM_CONTEXT_KNOWLEDGE_READING_ENABLED` false, `LISTING_GUARD_LLM_CONTEXT_TENANTS` empty. Synthetic fixture testing only. [AI-KB01](architecture/internal-ip-knowledge-base.md) |
| LLM judge and rewrite (ADR-036, 037, `docs/llm.md`; off) | `LISTING_GUARD_LLM_ENABLED` false, `LISTING_GUARD_LLM_JUDGE_ENABLED` false, `LISTING_GUARD_LLM_JUDGE_PROMPT_VERSION` `trademark-judge-2026-11` (ADR-051; `trademark-judge-2026-12` adds an evidence pack, not measured with a real model), `LISTING_GUARD_LLM_REWRITE_ENABLED` false, `LISTING_GUARD_LLM_REWRITE_MAX_PER_HOUR` 20, `LISTING_GUARD_LLM_REWRITE_MAX_ROUNDS` 1 (1 to 3; ADR-050, more provider requests per press above 1), `LISTING_GUARD_LLM_GROQ_KEY`, `LISTING_GUARD_LLM_CLOUDFLARE_KEY`, `LISTING_GUARD_LLM_CLOUDFLARE_ACCOUNT_ID`, `LISTING_GUARD_LLM_GEMINI_KEY` (secrets, all empty); `LISTING_GUARD_LLM_<GROQ\|CLOUDFLARE\|GEMINI>_LISTING_TEXT_ALLOWED` false (a provider receives no listing text until set). With it on and no key the API does not start |
| Policy monitor | `POLICY_MONITOR_STALE_DAYS` 90, `POLICY_MONITOR_KEEP_REPORTS` 12 |
| Shared network | `LISTING_GUARD_SHARED_NETWORK`, only with `docker-compose.prod.shared-network.yml` |

Secrets (never in Git, a command line, a ticket or a log): `POSTGRES_PASSWORD`, `TUNNEL_TOKEN`, `BACKUP_S3_SECRET_ACCESS_KEY`
and its access key, `SPRING_MAIL_PASSWORD`, `LISTING_GUARD_EMBEDDING_API_KEY`, `LISTING_GUARD_USPTO_ODP_API_KEY`,
`LISTING_GUARD_TSDR_API_KEY`, `LISTING_GUARD_LLM_GROQ_KEY`, `LISTING_GUARD_LLM_CLOUDFLARE_KEY`, `LISTING_GUARD_LLM_GEMINI_KEY`, `LISTING_GUARD_LLM_OPENROUTER_KEY`, the Cloudflare service token's secret, and every client API key.

### What was missing or off, compared with the template and the runbook

Fixed in this branch:

- `env.prod.example` did not list variables that Compose reads: `LISTING_GUARD_PLANS_ENABLED`, `LISTING_GUARD_FIXES_ENABLED`,
  `LISTING_GUARD_CONSOLE_MAX_ACTIVE_KEYS`, `POLICY_MONITOR_STALE_DAYS`, `POLICY_MONITOR_KEEP_REPORTS`, `USPTO_FILTERS`,
  `USPTO_STRICT`, `USPTO_ALLOW_OTHER_VERSION` and the `*_JAVA_TOOL_OPTIONS` of the sync and TSDR jobs. Added, commented.
- Six one-shot jobs had no memory cap (`admin`, `trademark-import`, `uspto-convert`, `batch-check`, `health-report`,
  `policy-diff`). Added (see [section 3](#3-resources-oracle-always-free-a1-2-ocpus-12-gb)).
- The runbook's `chown` list left out `policy-monitor`, and its `install -d -m 750 policies/raw/...` made the saved policy files
  unreadable by the container (uid 10001 is neither the owner nor in the group). The bootstrap now creates `policy-monitor`
  writable by uid 10001 and the runbook uses mode 755 for `policies/raw`.
- The nine console settings of ADR-027 (`LISTING_GUARD_CONSOLE_AUTH_MODE`, `..._ACCESS_*`) were in `env.prod.example` (added on `main`) but not in `docker-compose.prod.yml`, so a value in `.env` never reached the container and the Access sign-in could not be switched on. The compose file now forwards them with the application's own defaults.
- `backups/` (database dumps with every client's stored results) and `.tsdr-status.lock` were not in `.gitignore`.
  `.dockerignore` now keeps the runtime folders out of the build context.

Left as they are (choices or bigger items, [section 7](#7-open-items)): the development Compose file names two
variables differently (`PLANS_ENABLED`, `FIXES_ENABLED`); `LISTING_GUARD_IMAGE_ENABLED`, the rate limit, the retention periods
and `springdoc.api-docs.enabled` are not forwarded by the production Compose file, so they cannot be changed from `.env` (the image
checks are meant to stay off; the others keep their defaults).

## 3. Resources: Oracle Always Free A1, 2 OCPUs, 12 GB

The runbook sizes the VM at **2 OCPUs and 12 GB** and the Compose caps for it. Oracle's own Always Free limits (as recalled: up to
4 OCPUs and 24 GB of A1 in total and 200 GB of block volume) were **not** re-read in this review and A1 capacity can change
without notice (ADR-019): check the console before you rely on them.

**Measured here, idle and empty, amd64 Docker Desktop (not the A1 and not under load):** API 402 MiB of its 2 GiB cap, PostgreSQL
138 MiB of 4 GiB. The JVM in the API container: G1, `MaxHeapSize` 1.5 GiB (75 % of the 2 GiB cap), `JAVA_TOOL_OPTIONS` picked up.

| Consumer | Cap | Expected | Notes |
|---|---|---|---|
| Ubuntu, Docker, fail2ban | none | about 1 GB | plus a 4 GB swap file (a safety net, not capacity) |
| `postgres` | 4 GB | shared buffers 2 GB, `work_mem` 16 MB, 50 connections | the GIN trigram index of a large catalog is the unknown |
| `api` | 2 GB | heap up to 1.5 GB, 0.5 GB for metaspace, threads and buffers | one Hikari pool of 10 connections |
| `cloudflared` | none | small (not measured) | |
| `uspto-sync` | 3 GB | peak not measured | heap 75 % of the cap; it also loads PostgreSQL |
| `uspto-convert` | 3 GB (new) | holds one number per serial number, about 17 to 34 bytes each | `USPTO_MAX_DISTINCT_SERIALS` 20 million in the sync |
| `tsdr-status` | 1 GB | small | |
| `hf-convert` (ADR-030) | 3 GB | **measured on a dev machine:** 1.95 GiB in its container (DuckDB `memory_limit` 2GB + `-Xmx512m`), about 1 to 3 minutes | no database; 1500MB also works, 1GB does not; or run it elsewhere and copy the 104 MB `.jsonl` |
| `admin`, `batch-check`, `health-report`, `policy-diff`, `trademark-import` | 1 GB each (new), heap 70 % | a few hundred MB at most; `trademark-import` of the Hugging Face catalog (1.22 million records) peaked at 517 MB with `-Xmx768m` on a dev machine, about 5 minutes (ADR-030) | the imported catalog took 292 MB of database per version |

Worst cases on 12 GB: API 2 + PostgreSQL 4 + `uspto-sync` 3 + OS 1 = **10 GB**, about 11 GB with a second job. That fits, but not
with room to spare. **Run one heavy job at a time**; the sample crontab keeps them apart (backup 02:15, health report Monday
03:00, sync 11:00, TSDR Sunday 12:30), but a sync that runs longer than an hour and a half would overlap the Sunday TSDR run:
move that line later when the real sync time is known. Connections: the API's 10 plus one job's 10 stay under
`max_connections` 50.

**CPU:** two OCPUs are shared by all of it. Conversion and import are CPU and disk bound and will slow the API while they run; run
them outside the hours that clients call.

**Disk:** nothing here is measured. Consumers: the images (API 693 MB, PostgreSQL 631 MB, cloudflared), the PostgreSQL volume
(every retained catalog version is a full copy of its entries, `USPTO_SYNC_KEEP_VERSIONS` 3), the local dumps (14 by default; the
empty database dumped to 130 KB), `catalogs/raw/uspto-sync` (the backfile and daily zips, the `jsonl-1` files), Docker JSON logs
(10 MB × 3 per container), `logs/` and the reports. The sync refuses to start with less than 15 GB free and warns below 30 GB. If
you will run the sync, **create the VM with a boot volume of about 100 GB** (a proposal, not a measurement) rather than the
default, and re-measure after the first import.

**Proposals not applied** (they need a load test first): add `-XX:+ExitOnOutOfMemoryError` to the API's `JAVA_TOOL_OPTIONS` so an
out-of-memory ends the container and `restart: unless-stopped` brings it back instead of leaving it half alive; lower the API's
`MaxRAMPercentage` to 70 if `docker stats` shows the container near its 2 GB cap under load. Before go-live, send a few minutes of
realistic traffic (for example 20 concurrent `POST /api/v1/checks`) and read `docker stats --no-stream` and
`docker compose logs api`.

## 4. Security checklist for the public deployment

Tick each one on the real host. "Here" says what this review saw; the rest is yours.

| # | Check | Status |
|---|---|---|
| 1 | **Swagger off.** `LISTING_GUARD_SWAGGER_UI` is `"false"` in the production Compose file and the API refuses to start with `true` under `prod`. | Here: `/swagger-ui.html` and `/v3/api-docs` answer `401` without a key. |
| 2 | **No development key.** `LISTING_GUARD_DEV_API_KEY` is not forwarded and the API refuses it under `prod`. | Code and tests. |
| 3 | **Cloudflare Access** in front of `/console/*` (Allow, **the maintainer's e-mail only for now**) and `/health` (Bypass, or Service Auth with the monitor's own token). **None for `/api/v1/*`** (decision above). Run the checks "from outside" of [deploy-oracle.md §5](deploy-oracle.md#check-from-outside) and write down what Access answers. | **Yours.** Several Cloudflare behaviours are marked *chưa kiểm chứng* in the runbook. |
| 4 | **Ports.** Only `127.0.0.1:<API_PORT>` is published; PostgreSQL and `cloudflared` publish nothing; OCI ingress is SSH from your IP only. | Here: `127.0.0.1:18080->8080/tcp`, PostgreSQL `5432/tcp` unpublished. The OCI side is yours. |
| 5 | **Rate limit.** On: 60 requests a minute and a burst of 20, per client, in memory in the one API instance. | Here: 20 quick calls passed, then `429`. Not changeable from `.env`. |
| 6 | **API keys and the admin.** Keys are stored as SHA-256 only and shown once; revoking one takes effect within `auth-cache-ttl` (30 s). **There is no admin API key**: the admin is the one-shot job, so whoever can run `docker` on the host is the admin. Keep SSH key-only, `deploy` the only user, and the `docker` group small. Never run the admin job detached (`-d`): the key is printed to the terminal only. | Code; the bootstrap sets key-only SSH and fail2ban. |
| 7 | **Logs hold no listing text and no key.** The Tomcat access log is off and its pattern never prints the query string; Docker logs rotate at 10 MB × 3. | Here: after a key, a check and failed calls, the API log contained neither the key, the database password nor the listing text. A grep of the code found no log call that prints a listing field. The admin job's one-time key is on its terminal only. |
| 8 | **Secrets.** `.env` is `chmod 600` and in `.gitignore`; `backups/` is now in `.gitignore` too. | Fixed here. |
| 9 | **Backups restore.** Daily and weekly dumps to R2 with lifecycle rules (7 and 28 days), and **a restore tried**. | Here: the scripts' dump and restore worked on a throwaway database (34 migrations at the time, data intact). **Yours:** the same on the A1 or a scratch host, from an R2 download (the scripts take a local file; download it first), with the time it takes. |
| 10 | **Console** (only if enabled). HTTPS base URL, SMTP, Secure cookie, Access in front of `/console/*`. | Here: the API refuses to start misconfigured. A real sign-in is yours to try. |
| 11 | **The `tools` jobs are not exposed.** They have no port; they run only with `docker compose run`. | Compose file. |
| 12 | **Image and host updates.** Unattended upgrades and fail2ban from the bootstrap; Trivy scans the amd64 image at release (CRITICAL, fixed only); the base images `eclipse-temurin:21-jre` and `pgvector/pgvector:pg16` float and `cloudflared` is pinned (`2026.11.0`): update the tags on a schedule. | The arm64 image is not scanned. |
| 13 | **Retention.** Trademark, variation, personalization and image results are kept 30 days; buyer text is never stored. The health report's JSON is the only long-term record of counts. | Code and tests. |
| 14 | **No data of a single company** is in the repository, and the DEMO catalog is never served. | Convention; `capabilities` shows `demo`. |
| 15 | **`/api/v1/*` is public and protected by the API key and the rate limit alone.** The key is `lg_` plus 43 random characters, stored as SHA-256; the limit is per client and applies **after** the key check, so a request with no valid key is answered `401` and is not limited by the application (the API does not limit by IP). Cloudflare's edge is the only thing that stops a flood of keyless requests. | Here: a keyless and a wrong-key call answer `401 application/problem+json`. **Yours:** consider a Cloudflare rate-limiting rule for `/api/v1/*` ([section 7](#7-open-items)); whether your plan allows one was not checked. |

## 5. Smoke test after deploy

Set the key from your secret store (do not type it on the command line: it lands in shell history). Run the block **on the VM**,
with the loopback port, and again **from outside** with the public hostname: `/api/v1/*` has no Access application, so the same
requests work through Cloudflare with the API key alone. All of the requests below were run against the production Compose file
in this review (on the loopback port); the answers are what it gave.

```bash
cd /opt/listing-guard
export BASE=http://127.0.0.1:<API_PORT>          # from outside: https://<your hostname>
export LISTING_GUARD_API_KEY=...                  # a key made with the admin job
H="X-API-Key: $LISTING_GUARD_API_KEY"

docker compose --profile prod ps                                   # api and postgres healthy; only 127.0.0.1 published
curl -fsS $BASE/health                                             # 200 {"status":"UP"}
curl -sS -o /dev/null -w '%{http_code}\n' $BASE/api/v1/usage       # 401 (no key)
curl -sS -H "$H" $BASE/api/v1/capabilities                         # 200; trademark-risk available:false until a catalog is READY
curl -sSI -H "$H" $BASE/api/v1/usage | grep -i x-listing-guard-version   # the release you deployed, for example 0.11.0
curl -sS -H "$H" $BASE/api/v1/usage                                # 200 {"enforced":false,"plan":"FREE",...}
curl -sS -H "$H" "$BASE/api/v1/rulesets/ETSY/limits"               # 200; rulesetVersion etsy-2026-12, title_length 140 VERIFIED
curl -sS -H "$H" -H 'Content-Type: application/json' -d '{"marketplace":"ETSY","listing":{"title":"Handmade Mug","description":"A ceramic mug.","tags":["mug","Mug","gift_idea"],"price":{"amount":1999,"divisor":100,"currency_code":"USD"},"taxonomy_path":["Home & Living","Mugs"]}}' $BASE/api/v1/checks
                                                                   # 200 COMPLETED, summary {"errors":4,"warnings":1,...}; run it twice: "cached": true
curl -sS -H "$H" -H 'Content-Type: application/json' -d '<the same body>' $BASE/api/v1/trademark-checks
                                                                   # 503 code trademark-not-configured while no catalog is served; READY: 200
curl -sS -H "$H" "$BASE/api/v1/reports/summary?from=2026-11-01&to=2026-11-13"   # 200
curl -sS -o /dev/null -w '%{http_code}\n' -H "$H" -F 'metadata={};type=application/json' -F 'images=@/etc/hostname' $BASE/api/v1/image-checks
                                                                   # 503 image-checks-not-configured
curl -sS -o /dev/null -w '%{http_code}\n' $BASE/swagger-ui.html    # 401; /v3/api-docs without a key: 401
```

The variation and personalization requests are in [input-schema.md](input-schema.md#variation-checks): the Amazon family there
answers `200 COMPLETE`, and a personalization screening answers `200` with `INCOMPLETE` while no catalog is served.

**From outside only** (the checks of [deploy-oracle.md §5](deploy-oracle.md#check-from-outside)): a valid key gives `200`; no
key or a wrong one gives `401 application/problem+json` with a `requestId`, from the API; `GET /console/` with no identity gives
the Access sign-in page and never the console; `GET /health` gives `200 {"status":"UP"}` through the Bypass (or with the
monitor's token). Also confirm `X-Listing-Guard-Version` is the release you deployed.

**Console, only if enabled:** open `https://<hostname>/console` (the Access sign-in first, with the maintainer's e-mail), enter
the same e-mail on the console's own sign-in, open the link in the mail, press **Sign in**, then open **Check listing** and
**API keys**, create and revoke a key, and read **Report**.

**After a restart or an upgrade:** `docker compose --profile prod logs --tail=100 api` shows `Started`, no `ERROR`; the migration
history in `flyway_schema_history` includes successful migrations V48–V52 after upgrading from v0.10.0.

## 6. Release v0.11.0 and the manual steps, in order

Release notes: [v0.11.0](releases/v0.11.0.md). v0.10.0 was published on 2026-11-25 and is the active contract baseline.
Image 0.11.0 becomes deployable after the tag workflows succeed and both platforms are present.

**GitHub (before any server)**

1. Merge the release PR `chore/release-v0.11.0`. Set the actual release date in `docs/releases/v0.11.0.md` before tagging.
2. From the reviewed commit on `main` that includes the release notes and date, create and push the annotated tag:

   ```bash
   git switch main
   git pull --ff-only origin main
   git tag -a v0.11.0 -m "Listing Guard v0.11.0"
   git push origin refs/tags/v0.11.0
   ```

3. Check the **Release image** and **Release client SDK** workflows for `v0.11.0`. Verify the SDK at version 0.11.0 in GitHub Packages.
4. Verify GHCR can serve the fixed tag and its manifest lists both architectures. On the A1, pull only after that check succeeds:

   ```bash
   docker buildx imagetools inspect ghcr.io/thanhdatpb/listing-guard:0.11.0
   docker pull ghcr.io/thanhdatpb/listing-guard:0.11.0
   ```

5. Check `openapi.json`, `input-schema.json`, `contract-sha256.txt` and `compatibility-report.md` on the GitHub Release.
   Verify the asset checksums with `sha256sum -c contract-sha256.txt`, review the draft and publish it.
   The MCP jar may be attached separately after `./mvnw -B -pl mcp-server -am package`.
6. After publication, open a separate baseline PR (ADR-022). Copy both contract files byte for byte from the v0.11.0 tag into
   `docs/api/baseline/openapi-v0.11.0.json` and `docs/api/baseline/input-schema-v0.11.0.json`, replace the active v0.10.0
   files, set `baseline: v0.11.0` in `docs/api/breaking-changes.yaml` with empty exceptions, and run contract verification.

For an existing 0.10.0 VM, use [the upgrade procedure](deploy-oracle.md#upgrade-from-0100-to-0110).
The [catalog activation runbook](catalog-activation-runbook.md) is the next step for owner-based tiers.

**Oracle**

7. Create the **personal** Oracle account, home region **Tokyo**, plan **Always Free**, and **create a budget alert of 1 USD**
   before the VM. Keep the recovery codes and the account e-mail somewhere you can reach if your laptop is gone: nobody else can
   recover a personal account. A1 capacity in Tokyo was not checked.
8. Create the VM: Ubuntu 24.04 ARM64, `VM.Standard.A1.Flex`, **2 OCPUs and 12 GB**, boot volume about 100 GB, **no reserved IP
   needed**, a security list with **SSH (22) from your IP only** (if your IP changes you edit the rule in the OCI console). If it
   reports "Out of capacity", retry later; open nothing else.
9. Log in, get the repository onto the VM, run `sudo ./deploy/oracle/bootstrap.sh`, then **prove the `deploy` account logs in
   by key before you close the first session**.
10. Copy the repository into `/opt/listing-guard` and `chown` as in [deploy-oracle.md §3](deploy-oracle.md#3-bootstrap-the-host-and-prepare-the-release-files).
11. Create `.env` from `deploy/env.prod.example` (`chmod 600`): the required variables, `LISTING_GUARD_VERSION=0.11.0`,
    `COMPOSE_FILE=docker-compose.prod.yml:docker-compose.prod.cloudflared.yml`.

**Cloudflare**

12. Put the DNS zone on Cloudflare. Create a remotely-managed tunnel, put its token in `.env` as `TUNNEL_TOKEN`, and route the
    public hostname to `http://api:8080`. The compose file pins `cloudflared` `2026.11.0`; look at the releases page once more
    before you start it ([deploy-oracle.md](deploy-oracle.md#update-cloudflared)).

**Oracle again**

13. `docker compose --profile prod pull`, `up -d`, `ps`, and `curl --fail http://127.0.0.1:<API_PORT>/health`.
14. Create the first client and key with the admin job (`client create`, `key create`); store the key in the caller's secret
    store.

**Cloudflare again**

15. Create the Access applications **for `/console/*` (Allow, only your e-mail) and for `/health` (Bypass, or Service Auth with
    the monitor's token). Create none for `/api/v1/*`.** Decide whether `/login`, `/login/verify`, `/logout` and `/console` also
    need an application (they are not under `/console/*`), and run the checks from outside. Optionally add a Cloudflare
    rate-limiting rule for `/api/v1/*` ([section 7](#7-open-items), item 3).

**Backups and schedule**

16. Create the R2 bucket and an API token, add lifecycle rules (7 days on `daily/`, 28 on `weekly/`), install the AWS CLI on the
    VM, fill the `BACKUP_S3_*` variables, run `deploy/oracle/backup.sh` by hand and see the object in R2.
17. **Rehearse a restore** from that dump on a scratch host or database, with `deploy/oracle/restore.sh`, and note the time. With a
    personal account this is the recovery path if the VM or the account is lost.
18. Install the schedule: `crontab deploy/oracle/crontab.example` (as `deploy`), after reading the times.

**Verify and watch**

19. Run the [smoke test](#5-smoke-test-after-deploy) on the VM and from outside; send a few minutes of realistic load and read
    `docker stats`.
20. Add an uptime monitor on `/health` (through the Bypass application or a token it can send) and check that the 1 USD Oracle
    budget alert exists.

**Later, when you decide**

21. The console (SMTP provider, HTTPS base URL, the Access application on `/console/*`), a real trademark catalog (USPTO data and
    its terms, the converter verified against a real file), the TSDR key and the Roadmap items of the README.

## 7. Open items

Not changed here because each is a behaviour change, a decision or a larger piece of work. Items 1 and 2 are the two pieces of
work left open by the decision to keep Access off `/api/v1/*`.

1. **Limit console sign-ins by `CF-Connecting-IP`.** The "30 per remote IP per 15 minutes" limit takes
   `request.getRemoteAddr()` (`ConsoleLoginController`), the address of the TCP peer, which behind Cloudflare Tunnel is the
   `cloudflared` container. Every user therefore shares one bucket of 30 sign-in requests per 15 minutes (the limit of 5 per
   e-mail is unaffected). The real client address is in the `CF-Connecting-IP` header. To use it safely the API must trust that
   header **only when the peer is the tunnel connector** (a configured list of trusted proxy addresses or the Compose network);
   otherwise anyone who can reach the port, including a container on the optional shared network, could choose the bucket it
   falls into. It needs a setting (off by default, so nothing changes), tests with a forged header, and a change to
   `docs/deployment.md`, which today says forwarded-IP headers are not trusted. Until then a burst of sign-in requests from one
   person can lock the others out of the console for up to 15 minutes. With the console off or used by one person this does not
   matter.
2. **Optional Access service-token headers in the MCP server.** The MCP server sends only `X-API-Key`; the Java client SDK it
   uses already has `cloudflareAccess(clientId, clientSecret)`. Add two optional settings (names to be decided, for example
   `LISTING_GUARD_MCP_ACCESS_CLIENT_ID` and `LISTING_GUARD_MCP_ACCESS_CLIENT_SECRET`, both or neither, never logged or echoed)
   that pass the headers to the SDK, with an ADR-017 amendment, `docs/mcp.md` and tests against the stub API. With them an
   operator could later put a Service Auth application in front of `/api/v1/*` and still use the MCP server. It is optional: with
   the settings absent nothing changes.
3. **A keyless request is not rate limited by the application.** The limiter runs after the key check and counts per client, so a
   request with no valid key is answered `401` and no limit applies to it. A request with no `X-API-Key` header costs nothing;
   a wrong key costs the lookup of its hash, and the same wrong key is remembered for 30 s (`auth-cache-ttl`), but a flood of
   different wrong keys was not tested. Without Access on `/api/v1/*`, only Cloudflare's edge stands between the internet and
   that work. Options, none built: a Cloudflare
   rate-limiting rule for `/api/v1/*` (whether the free plan allows one was not checked), or an IP-based limit in the
   application, which needs the trusted `CF-Connecting-IP` of item 1.
4. **The `linux/arm64` image was never run on ARM64 hardware**, and the arm64 image is not scanned. Run the smoke test on the A1
   before relying on it, or add an arm64 runner to the release workflow. A1 capacity in Tokyo was not checked either.
5. **Settings that cannot be changed from `.env`** (not forwarded by `docker-compose.prod.yml`): the rate limit, the retention
   periods, `springdoc.api-docs.enabled`, `LISTING_GUARD_IMAGE_ENABLED`. Forward the ones you need; keep the image checks off until
   ADR-008's bounded decoder and upload staging exist.
6. **Load, memory and disk are unmeasured** (above); the API's `ExitOnOutOfMemoryError` and heap share are proposals.
7. **The sample crontab can overlap the TSDR line with a long sync**; set the times after the first real sync.
8. **No catalog is verified**: trademark checks are not usable for real until the converter is checked against a real USPTO file,
   a catalog is imported and its terms are checked; the sync's ODP download and the TSDR calls need keys and a first real run
   (ADR-009).
9. **`/v3/api-docs` stays on behind a key**; the start-up warns about it. Disable it with a forwarded setting if you prefer.
10. **Base images float** (`eclipse-temurin:21-jre`, `pgvector/pgvector:pg16`). The build, the tests (`ci.yml`, `pom.xml`
    `java.version`) and the image all use Java 21: the image used to build and run on Java 25 while CI used 21, so code that
    compiled in CI could fail in the image build (found by ADR-036's `LlmCache`). Pin by digest when you decide.
11. **The Chrome extension** (another repository) was not reviewed. With no Access on `/api/v1/*` it needs only an API key, which
    a browser extension must store somewhere the extension can read: how it does that is its own design.
12. **A personal Oracle account has one owner.** If the account, the VM and the laptop are all lost, the repository, a copy of
    `.env` kept off the VM and the R2 backups are the only way back. Keep the `.env` copy and the R2 credentials in a password
    manager you can open without the laptop.
13. **ADR-019 is still `Proposed`.** Its questions are answered (the decisions of 2026-11-13); change its status when you accept it.
14. **A real catalog makes nearly every listing `HIGH`** (found on 2026-11-18, [section 8](#8-v090-pre-release-checks-and-results)). Decide
    how the catalog is served to staff before you turn it on: a generic and short word policy (`generic_words`, `common_word`), the
    `product_type`, or the client watchlist alone.
15. **The API logs a generated Spring Security password at every start** (`Using generated security password`). It gives no access
    (tried against `/api/v1/*`, `/console/` and `/v3/api-docs`: `401` and `302`), but a secret-looking line in a production log
    is noise that a log scan will flag; excluding `UserDetailsServiceAutoConfiguration` is a small code change, not made here.
16. **`deploy/oracle/restore.sh` fails over a database that is newer than the dump**: it runs `pg_restore --clean --if-exists
    --exit-on-error`, which cannot drop the old catalog tables that the V31, V32 and V34 foreign keys now depend on. Restore a
    pre-upgrade dump into an empty database ([deploy-oracle.md](deploy-oracle.md#upgrade-from-an-older-release-to-090)).

## 8. v0.9.0: pre-release checks and results

Made on 2026-11-18 on the branch `chore/release-v0.9.0` (main at `9ac1f3a`, PR #118 merged), on a Windows 11 machine with Docker
Desktop (**linux/amd64**, 12 CPUs, 10 GB for the Docker VM). Nothing here ran on ARM64 hardware, on Oracle or behind Cloudflare. The
throwaway `.env` was made from `deploy/env.prod.example` (placeholders replaced, console on with a local Mailpit); no real secret was
used. Each row says what was run, so that you can repeat it.

| # | Check | Result |
|---|---|---|
| 1 | `./mvnw -B verify`, all 14 modules, PostgreSQL 16 in Testcontainers | **BUILD SUCCESS**, 12 min 50 s (the API module 10 min 51 s), **3,239 tests, 0 failures, 0 errors, 0 skipped**. It includes the ADR-022 compatibility check, `ListingEvalGateTest` and the Java client SDK tests. |
| 2 | `./mvnw -B -pl contract-tools verify` against the `v0.6.0` baseline | Passed (105 tests): 44 additive changes, 4 other non-breaking, and the 3 breaking changes **of the document** that `docs/api/breaking-changes.yaml` already declares (no wire change; see the [release notes](releases/v0.10.0.md#endpoints-and-contract)). The baseline was not touched. |
| 3 | `docker build --platform linux/amd64 --build-arg LISTING_GUARD_RELEASE=0.9.0 .` | Built; 662 MB, JRE 21.0.13. A container started from it answered `X-Listing-Guard-Version: 0.9.0`. |
| 4 | `.github/workflows/release-image.yml` read against the tag flow | `on: push: tags: v*.*.*`. `docker/metadata-action` takes `type=match,pattern=v(.*),group=1` (so `v0.9.0` gives `0.9.0`) and `latest`. **Both** image builds pass `LISTING_GUARD_RELEASE=${{ steps.metadata.outputs.version }}`; the Dockerfile turns it into `-Dlisting-guard.release`, which `build-info` writes into the jar. The push step builds `platforms: linux/amd64,linux/arm64` after a Trivy scan (critical, fixed only) of the amd64 image. `publish-contract` checks that the baseline `v0.6.0` is a tag and an ancestor, runs `contract-tools verify` and attaches the four contract files to the GitHub Release (a draft made from `docs/releases/v0.9.0.md` when none exists). `release-client` takes the version from the tag. |
| 5 | `docker compose config` for `docker-compose.prod.yml` (all profiles), `+ cloudflared`, `+ cloudflared + shared-network` | Valid in all three. The defaults it printed keep everything off: `LISTING_GUARD_LLM_*` false, plans, fixes, console, TSDR finding status, activation log false; Swagger false. |
| 6 | Production Compose run with the `.env` made from the sample: `up -d`, admin job, smoke test | A fresh database applied **42 migrations**; started in 11.5 s; API 410 to 520 MiB of its 2 GiB, PostgreSQL 105 MiB at rest. **36 of 36** requests of the smoke test passed (the table below). A first run showed 3 failures; all three were faults of my script (the bulk form, the console account having its own client, `reports/summary` needing `from` and `to`), not of the API. |
| 7 | Every variable that `docker-compose.prod.yml` reads is in `deploy/env.prod.example` | After this change, yes. It was **not** true before: the LLM variables, `LISTING_GUARD_LLM_REWRITE_*` (read by the application, **not forwarded by Compose**, so the rewrite button could not be switched on from `.env`) and four `HF_*` variables were missing. They are added (commented, off) and forwarded. |
| 8 | A real catalog: import, activate, latency, roll back | See [below](#the-catalog-measured-on-the-real-hugging-face-build). |
| 9 | Upgrade rehearsal: published `0.6.0` image, a stored check, `pg_dump`, then `0.9.0` | See [below](#upgrade-and-rollback-rehearsal). |
| 10 | Console in `CLOUDFLARE_ACCESS` mode, no SMTP, a fake team domain | The API started; `/login` offers no e-mail form; `GET /console/` with no assertion, with an unsigned `Cf-Access-Authenticated-User-Email` and with a garbage `Cf-Access-Jwt-Assertion` all answered `302 /login?access=denied`. A real Cloudflare team and a signed assertion were not tried. |
| 11 | The `linux/arm64` image **under QEMU emulation on amd64** | Built; started in 123 s and served `/health`, `X-Listing-Guard-Version: 0.9.0` and two trademark checks (3.8 and 5.7 s). **This is emulation, not ARM hardware, and its speed says nothing about the A1.** |

**Smoke test of row 6** (`/health`, the API, the public brand files, the console in the e-mail link mode, every console page, one listing check, one bulk check, the watchlist, the re-audit, the report), run with the script of the review against `http://127.0.0.1:<API_PORT>`:

| Request | Answer |
|---|---|
| `GET /health` | `200 {"status":"UP"}` |
| `GET /api/v1/usage` with no key, with a key | `401`, `200`; `X-Listing-Guard-Version: 0.9.0` |
| `GET /api/v1/capabilities` | `200`; `image-checks` `available: false`, trademark catalog `DISABLED` |
| `POST /api/v1/checks` (the README mug), twice | `200 COMPLETED`, 4 errors and 1 warning; the second answer `cached: true` |
| `POST /api/v1/trademark-checks` with no catalog | `503 trademark-not-configured` |
| `GET /brand/tokens.css`, `/brand/app.css`, `/brand/favicon.ico` with no sign-in and no key | `200`, `Cache-Control: max-age=31536000, public, immutable` |
| `GET /console/` with no session | `302 /login` |
| Console sign-in: `POST /login`, the e-mail (Mailpit), `POST /login/verify` | `302 /console`; the pages home, check, bulk, history, re-audit, watchlist, stats, report and API keys all `200` (the console in `vi`) |
| `POST /console/check` (Check listing) | `200`, findings shown |
| Bulk check: paste three rows, `prepare`, `run` | `200`; the rows A1, A2, A3 and the summary pills |
| Console issues an API key; `PUT /api/v1/trademark-watchlist`; the console Watchlist page; a trademark check | `200`; the entry is listed; the check finds `watchlist_match` with no catalog |
| Re-audit: an Etsy export of two listings uploaded twice | `200` both times, the result page rendered (the comparison with the first run was not checked beyond that) |
| `GET /console/history`, `/console/report`, `GET /api/v1/reports/summary?from=...&to=...` | `200` |

### The catalog, measured on the real Hugging Face build

The file was the one `hf-convert` made on 2026-11-16 (`hf-uspto-2026-10.jsonl`, 1,224,122 marks, build data through 2026-10-31, sha256
`9cad195f...`), imported from a copy of `catalogs/` by the production Compose `trademark-import` job at its default 1 GB cap. This
machine, amd64, nothing else running.

- **Import**: 1 min 28 s from `docker compose run` to the end (includes the container's start), 1,224,122 records read, 183,343 merged,
  **1,040,779 entries** loaded. A second version with `include_classes: [25]` (357,461 entries) took about 30 s. The database was
  404 MB with both (`trademark_entry` and its indexes 392 MB).
- **Activation**: `admin catalog activate <version>`, and the API served it (`READY`) **41 s later** with no restart
  (`TRADEMARK_FOLLOW_ACTIVATION=true`, the log is read every minute). A second activation was served after 24 s; `admin catalog
  rollback` brought the first version back after 54 s. `catalog list` showed both versions and the activation history as
  [deploy-oracle.md section 8b](deploy-oracle.md#8b-a-trademark-catalog-from-the-hugging-face-rebuild-convert-elsewhere-copy-import-activate)
  describes.
- **Time of a trademark check**, `POST /api/v1/trademark-checks`, **20 distinct sample listings** (an invented title, a one-sentence
  description and five tags each), one at a time after three warm-up requests, on the full catalog:
  **average 972 ms, median 936 ms, p95 1,128 ms** (the 19th of 20), fastest 837 ms, slowest 1,186 ms. The same listing again is
  answered from the cache in **11 to 12 ms**. A shorter listing (a one-line description) took about 0.35 to 0.55 s. **This is
  amd64 on a 12-CPU laptop, one request at a time.** It is not the A1 (2 OCPUs shared with PostgreSQL), not under concurrent load,
  and not a sizing result.
- **What the checks returned: every sample listing is `HIGH`.** 20 of 20 had `riskLevel` `HIGH`, with 12 findings on average with a
  neutral one-line description (7.8 of them `HIGH`) and 27 on average with a description of one ordinary sentence (17.8 `HIGH`). Ten
  of the twenty carry no brand name at all (a candle, a cutting board, a dog collar). The `HIGH` findings are exact matches of single
  ordinary words that are registered or pending marks: `MUG`, `BLUE`, `SHIRT`, `GOLD`, `ART`, `BAG`, `HAND`, and, when the description
  is a sentence, `TO`, `IN`, `MADE`, `SHIPS`. A plain "Handmade Mug" listing is `HIGH` too. `product_type=mug` lowered the mug listings (16 to 9 and 15 to 6 `HIGH` findings) and no more. The cause
  is in the data and the rules: the converter sets no `common_word`, the `generic_words` list of the ruleset ships empty, and a
  one-word exact match is `HIGH`. **This is an indication from 20 invented listings, not a measured false-positive rate** (nobody
  labelled which findings are right), but it says that serving this catalog as it is gives staff a `HIGH` on everything. The client
  watchlist does not have the problem. It is in the [open items](#7-open-items) (14).

### Upgrade and rollback rehearsal

A throwaway database: the published image `ghcr.io/thanhdatpb/listing-guard:0.6.0` (27 migrations), a client, one Etsy and one Amazon check,
then `pg_dump -Fc`, then the new image on the same database.

| Step | Result |
|---|---|
| Start `0.9.0` on the `0.6.0` database | Flyway applied **15 migrations, V28 to V42, in about 1 s** on this small database; started in 8 s; `flyway_schema_history` 42 rows; the `X-Listing-Guard-Version` header says `0.9.0`. Real data would take longer (V28 and V38 change tables of stored results; V28 uses constant defaults, no rewrite). |
| The old results | `GET /api/v1/checks/{id}` of the check made by `0.6.0` answered `200`; the same Etsy request was `cached: true` (`etsy-2026-12` unchanged); the Amazon one was computed again (`amazon-2026-12c`). As the notes say. |
| **`0.6.0` again on the V42 schema, no restore** | It started, `/health` `200`, the cached checks were answered, and with `LISTING_GUARD_PLANS_ENABLED=true` and the client on `SELLER` (so the `image-checks` plan row is read) `/api/v1/usage` and a check answered `200`. Flyway did not object to the 15 migrations it does not know. **Small data, a handful of endpoints, the console not tried: a promising result, not a promise.** |
| **Restore the pre-upgrade dump over the upgraded database** with the flags of `deploy/oracle/restore.sh` (`--clean --if-exists --exit-on-error`) | **Failed**: `cannot drop constraint trademark_catalog_version_pkey ... other objects depend on it` (the V31, V32 and V34 foreign keys). The script would leave the API stopped. |
| Restore the dump into a **freshly created empty database** (`DROP DATABASE ... WITH (FORCE)`, `CREATE DATABASE`, `pg_restore --no-owner --exit-on-error`) and start `0.6.0` | Worked: 27 migrations, `/health` `200`, the old check readable. This is the procedure [deploy-oracle.md](deploy-oracle.md#upgrade-from-an-older-release-to-090) now gives. |

### Changed by this review

`LISTING_GUARD_LLM_REWRITE_ENABLED` and `..._MAX_PER_HOUR` forwarded by `docker-compose.prod.yml`; the LLM variables and four `HF_*`
variables added to `deploy/env.prod.example`; [deploy-oracle.md](deploy-oracle.md) gained the upgrade and rollback steps, section 8b
(a catalog converted on another machine) and section 10 (the LLM, off); README, the release notes and this page now describe v0.9.0.
No code and no behavior of the API changed.

### Not measured

The false-positive rate on the real catalog; the time of a check on the A1, under load or with a second request in flight;
anything on ARM64 hardware (the emulated run above is not that); the memory of a heavy job next to the API on 12 GB; the disk after a
second month's catalog; Oracle, Cloudflare Access with a real team and a real SMTP server; the console in a real browser on this
build (the screenshots of ADR-042 were taken at 375, 768 and 1280 px); `backtest` on a labelled file; the LLM with a real key;
the real USPTO download and TSDR.

**A problem of the build, not of the code:** the first `./mvnw verify` of this review failed in the API module because the Red Hat
Java language server of VS Code had written its own compiled classes (with `Unresolved compilation problems`) into
`api/target/classes` while branches were being switched, and Maven kept them. Deleting the module `target/` folders and building
again fixed it. Close the editor's Java server, or delete `target/`, before the verify that gates a tag.


## Catalog distinctiveness sau V48

Chưa đo, maintainer đo trên máy có dữ liệu. Thực hiện [convert, import và activate](trademark-catalog.md#tín-hiệu-distinctiveness-jsonl-2)
với một label mới. Ghi thời gian convert/import, kích thước file, số serial sống sau lọc, số entry sau gộp, phân bố
STRONG/ORDINARY/WEAK và SHA-256 của từ điển nếu dùng. Rà ít nhất 20 ví dụ mỗi tier nếu đủ mẫu. Giữ danh sách nhãn và report thật ngoài Git.
So sánh severity trước và sau trên cùng listing mẫu, cùng ruleset sau khi kích hoạt catalog mới.


### Hiệu chỉnh trademark 2026-12

**Catalog thật chưa đo.** Không có lần chạy lại 20 listing lịch sử trong môi trường tổng hợp. Trên máy có dữ liệu,
giữ cùng catalog `jsonl-2`, cùng mẫu và cùng cấu hình LLM tắt. Chạy từng listing với `2026-11b` và `2026-12`,
ghi HIGH/MEDIUM/LOW theo listing và p50/p95 của các lượt chưa cache cho mỗi ruleset. Ghi phiên bản catalog và
từ điển. Các số liệu cũ ở mục đo Hugging Face tiếp tục là mốc lịch sử.


### Owner-based distinctiveness: chưa đo

Schema owner đã đối chiếu ở revision cố định. Phân bố tier, thời gian và mức chiếm đĩa trên catalog thật chưa đo. Xem [runbook kích hoạt catalog](catalog-activation-runbook.md) để chuyển đổi, import và so sánh hai ruleset trên probe trước khi đổi pilot.

## Listing workspace (ADR-059)

The workspace is off by default (`LISTING_GUARD_WORKSPACE_ENABLED=false`): with it off no bean exists, the Console has no menu entry for it,
every `/console/workspace` path answers 404 and no workspace table is read or written. Switching it on needs the Console, the two multipart
variables raised to at least the import limit (the start-up check names the variable), and a restart. Details and steps are in
[the workspace guide](workspace.md).

- **Backup.** The workspace lives in PostgreSQL (`workspace_*`, migration V57), so the existing backup and restore scripts already include it, the original
  Excel template files (`bytea`) and any uploaded file that is waiting between the steps of an import (kept at most one hour, deleted when the import is written or
  cancelled, and when the next file is uploaded after it has expired). There is no other store to back up. A client's data can be exported and removed with the
  `workspace export` and `workspace purge` admin commands (they work with the flag off).
- **Size, estimated from the structure, not measured.** A listing keeps each non-blank cell once under its column key plus the standard fields, so a flat file of
  about 300 columns with about 60 filled cells is in the order of 5 to 10 KB of JSON per listing; 10,000 listings are therefore in the order of 50 to 100 MB. Each
  listing also keeps the last `LISTING_GUARD_WORKSPACE_HISTORY_KEEP` (20) versions or versions newer than `LISTING_GUARD_WORKSPACE_HISTORY_KEEP_DAYS` (14) days.
  Twenty changes per listing would multiply that estimate by about twenty; frequent edits within 14 days can retain more. Each template version keeps its Excel file (at most `LISTING_GUARD_WORKSPACE_MAX_TEMPLATE_BYTES`, 10 MB) and a staged upload is at most the
  import limit (20 MB). **Not measured**: the real size and the time and memory of a 10,000-row import on real files. To measure, follow the steps in the
  [workspace guide](workspace.md#8-chưa-làm-chưa-đo).
- **Not verified**: no real Amazon template has been compared with the workspace, and nothing was run on Docker Compose, ARM64, Oracle or Cloudflare for it.

## Workspace background audit (ADR-061)

Off by default (`LISTING_GUARD_WORKSPACE_AUDIT_ENABLED=false`; needs the workspace and the Console). With it off no bean exists, nothing is queued or read, the workspace pages
are what ADR-059 made them and the audit's paths answer 404. Settings: `LISTING_GUARD_WORKSPACE_AUDIT_ENABLED`, `_CONCURRENCY` (2, at most 8), `_SCHEDULE_CRON` (empty: no periodic audit),
`_KEEP_RUNS` (30), `_POLL_INTERVAL`, `_LEASE`, `_DRIFT_INTERVAL`, `_MAX_FINDINGS`; and for the e-mail `LISTING_GUARD_WORKSPACE_ALERTS_EMAIL_ENABLED` (false), `_DAILY_CAP` (3),
`_EXCERPT_CHARS`, `_MAX_ROWS`. The e-mail needs `SPRING_MAIL_HOST` and `LISTING_GUARD_CONSOLE_MAIL_FROM` (the API refuses to start otherwise, except in the `dev` profile, which logs the e-mail).
Run one API instance: the queue is the PostgreSQL table `workspace_audit_run`, there is no broker. Details: [the workspace guide](workspace.md#9-rà-nền-tô-đỏ-và-email-adr-061).

- **Backup.** Migration V58 adds `workspace_audit_run`, `workspace_listing_audit`, `workspace_listing_finding`, `workspace_alert_pref` and `workspace_alert_log`, all in PostgreSQL and in the
  existing backup. `workspace purge` deletes them with the rest of the client's workspace data and `workspace export` adds the latest audit to each listing.
- **Quota.** An audit uses the client's monthly quota like any check. After a new catalog every audited listing needs one new trademark analysis (the catalog version is part of the
  cache identity), so a client with 5,000 listings uses up to 5,000 units of the trademark pack for each new catalog version and each watchlist change that alters the fingerprint. The
  run stops with the note "quota" when the month's units are used up.
- **Size, estimated from the structure, not measured.** Each listing keeps one audit row (about 400 bytes) and at most `..._MAX_FINDINGS` (100) findings of about 0.5 to 1 KB, usually
  a few; 5,000 listings are in the order of a few MB.

### Measured: the compute part, without a database (synthetic)

`WorkspaceAuditMeasureTest` (off unless `-Dworkspace.audit.measure=true`) audits 5,000 synthetic Etsy listings (a title, 13 tags, a description; one in twenty carries a mark of the
catalog with its own case, punctuation and extra spaces) against a synthetic catalog of 500,000 invented marks held in memory with a trigram index (the way `pg_trgm` answers; the plain
`InMemoryTrademarkCatalog` compares each form with every mark and cannot serve this size). Per listing it does what an audit does outside PostgreSQL: the input hash, the rules with their
positions, the trademark scan, the mapping of every span to the stored text, the marked pieces of the detail page, and the alert summary.

| What | Measured |
| --- | --- |
| Listings / catalog marks | 5,000 / 500,000 |
| Catalog build | 2.4 s |
| Heap with the catalog | 110 MB (the catalog itself about 95 MB) |
| Audit of all listings, one thread | 119 s, about 42 listings per second |
| Per listing, median / p95 / max | 23.2 / 31.2 / 139 ms |
| Peak heap during the audit | 344 MB (sum of the heap pool peaks) |
| Trademark findings, high or medium | 18,710, every one mapped to a span in the stored text |
| Alert summary of 3,347 rows | 80 ms, 4,101 characters (40 rows shown, the rest counted) |

Environment: OpenJDK 21.0.13.1, 4 processors, 3.4 GB heap, a cloud development container (not the Oracle ARM64 server). The listings and marks are invented and fuzzy matches are frequent in
them, so the number of findings says nothing about real listings. Command:

```bash
./mvnw -B -pl api test -Dtest=WorkspaceAuditMeasureTest -Dworkspace.audit.measure=true \
    -Dworkspace.audit.measure.listings=5000 -Dworkspace.audit.measure.marks=500000   # api/target/workspace-audit-measure.md
```

### Not measured

- **A run on PostgreSQL**: queue claims, reads and writes of 5,000 listings, the `pg_trgm` lookups of the real catalog, and the time and memory of the whole run on the server. To measure on the
  PC or the server: import 5,000 listings (workspace guide, section 5), set `LISTING_GUARD_WORKSPACE_AUDIT_ENABLED=true`, start with `docker compose up --build`, open **Rà nền**, press
  **Rà lại tài khoản** and read the start and finish times of the run in the history table (or `SELECT started_at, finished_at, total, done FROM workspace_audit_run ORDER BY created_at DESC`);
  read the peak memory with `docker stats` while it runs.
- **The real USPTO catalog and real listings**, the **ARM64 server**, **real SMTP** and a **browser** (no Playwright run for the new pages).

## Console: hiệu năng (ADR-065)

Ngân sách của một request Console và số đo thật trên máy phát triển. **Một máy duy nhất**: PostgreSQL 16, server Spring Boot và `curl` cùng chạy trong một container cloud, bộ nhớ đệm đã nóng, dữ liệu tổng hợp.
**Chưa đo** trên Oracle A1 qua Cloudflare Tunnel (xem "Chưa đo" bên dưới).

| Chỉ tiêu | Ngân sách |
| --- | --- |
| Danh sách kho, 100.000 listing, p95 phía server (`time_starttransfer`) | < 500 ms |
| Trang một listing, p95 | < 400 ms |
| Trang chủ / bảng điều hành, p95 | < 800 ms |
| HTML của một trang | < 150 KB |
| JavaScript của một trang | < 30 KB truyền đi (đã nén) |
| Câu SQL của một request | ≤ 15, không N+1 |

### Cách đo lại

```bash
eval "$(scripts/test-db-local.sh)"                      # PostgreSQL 16 + pgvector cục bộ, một database mới lg_test_*
./mvnw -B -pl api -am -DskipTests package
LISTING_GUARD_CONSOLE_ENABLED=true LISTING_GUARD_CONSOLE_COOKIE_SECURE=false LISTING_GUARD_CONSOLE_BASE_URL=http://localhost:8099 \
  LISTING_GUARD_WORKSPACE_ENABLED=true LISTING_GUARD_MULTIPART_MAX_FILE_SIZE=25MB LISTING_GUARD_MULTIPART_MAX_REQUEST_SIZE=60MB \
  SPRING_DATASOURCE_URL=$LG_TEST_JDBC_URL SPRING_DATASOURCE_USERNAME=listingguard SPRING_DATASOURCE_PASSWORD=listingguard SERVER_PORT=8099 \
  java -jar api/target/listing-guard-api.jar --spring.profiles.active=dev > server.log 2>&1 &   # lần đầu chạy Flyway, tạo schema
scripts/seed-perf-data.sh                                # 100.000 listing, 30 tài khoản bán, 20.000 lượt kiểm; chỉ client "perfsynth", chỉ trên 127.0.0.1
scripts/measure-console-pages.sh --url http://localhost:8099 --log server.log --runs 20 --strict
# chế độ workspace có rà nền: thêm LISTING_GUARD_CONSOLE_MODE=workspace LISTING_GUARD_WORKSPACE_AUDIT_ENABLED=true LISTING_GUARD_WORKSPACE_AUDIT_AUTO_START=false
```

Đăng nhập là link của profile `dev` trong log (đúng cách các script trình duyệt đăng nhập); mỗi email chỉ được xin link 5 lần trong 15 phút, nên khi đo nhiều lần liên tiếp thì
`DELETE FROM console_login_rate_limit` ở database đo (bảng của database tạm này, không phải của client thật).

### Số đo (2026-11-28, 100.000 listing, 30 tài khoản, 20 lần mỗi trang, p50 / p95 ms)

"Trước" là `main` (không chỉ mục trigram, không nén); "sau" là nhánh này, lần đo thứ hai sau khi làm nóng. Hai cột sau là hai lần đo của cùng bản build, để thấy độ nhiễu của máy (khoảng ±20 ms).

| Trang | Trước | Sau, lần 1 | Sau, lần 2 | Ngân sách |
| --- | --- | --- | --- | --- |
| Trang chủ | 51 / 65 | 53 / 62 | 70 / 88 | < 800 |
| Danh sách (trang 1) | 79 / 91 | 111 / 125 | 127 / 155 | < 500 |
| Danh sách, tìm "amber mug" | **180 / 227** | **57 / 63** | **68 / 95** | < 500 |
| Danh sách, lọc trạng thái + sàn | 22 / 27 | 50 / 65 | 55 / 74 | < 500 |
| Danh sách, **trang cuối** (offset 99.950) | 297 / 349 | 308 / 336 | 342 / 413 | < 500 |
| Một listing | 18 / 26 | 24 / 43 | 24 / 31 | < 400 |
| Tài khoản bán và template (30 tài khoản) | 35 / 44 | 62 / 86 | 54 / 80 | không có |
| Thống kê / Khoá API | 14 / 18; 10 / 12 | 16 / 22; 15 / 17 | 18 / 24; 16 / 22 | không có |

- **Tìm kiếm nhanh hơn 3 đến 4 lần** nhờ V62 (`COUNT` từ 94 ms xuống 0,3 ms, trang từ 61 ms xuống 4 ms trong `EXPLAIN ANALYZE`); từ khoá dưới ba chữ vẫn quét bảng (95 ms ở `COUNT`).
- **Danh sách và các trang khác chậm hơn khoảng 30 ms: đó là nén gzip, không phải template.** Trên cùng bản build, danh sách trang 1 là 81 / 100 ms nếu client không xin gzip và 110 / 129 ms nếu có; gzip đưa trang 84 KB xuống
  8 KB. Nén thêm 30 ms ở byte đầu (Tomcat nén trước khi gửi byte đầu) và bớt 76 KB ở dây: với mạng 5 Mbps là khoảng 120 ms. Cloudflare cũng nén ở cạnh biên; nếu thấy 30 ms đáng kể hơn dây, tắt bằng
  `LISTING_GUARD_COMPRESSION_ENABLED=false`. Mọi chỉ tiêu vẫn nằm trong ngân sách với nén bật.
- **Trang cuối** (tệ nhất của OFFSET) p95 336–413 ms < 500: **giữ OFFSET, không dùng keyset** (ADR-065 §6). Ở SQL: trang 229 ms + `COUNT` 44 ms (`EXPLAIN ANALYZE`, trước khi nén); đây là chỗ gần ngân sách nhất. Nửa triệu listing trên máy này sẽ vượt.
- **Chế độ workspace có rà nền** (menu đếm "rủi ro mới" ở mọi trang): thêm khoảng 25 ms mỗi trang (home 120 / 146, danh sách 141 / 162, trang cuối 342 / 387, một listing 50 / 67, Khoá API 40 / 50). Trước khi có chỉ mục
  `ix_workspace_listing_audit_new_risk` cùng bản build thêm khoảng 70 ms (nó đếm trạng thái của cả 100.000 listing ở mọi trang). Phần còn lại là PostgreSQL chọn hash join với quét bảng cho 2.380 dòng "rủi ro mới" (25 ms);
  chưa tối ưu thêm.
- **HTML**: 18–85 KB cho trang listing và danh sách; **trang tài khoản bán với 30 tài khoản là 129 KB (136 KB trước), gần ngưỡng 150 KB**: mỗi tài khoản là một thẻ và một bảng template. Cần phân trang hoặc thu gọn nếu
  số tài khoản tăng gấp đôi. Nén: 129 KB còn 7 KB.
- **JavaScript truyền đi**: trang danh sách 19 KB (htmx 17 KB nén + `selection.js` và `shortcuts.js`), các trang khác 1–5 KB; cả hai dưới 30 KB. Chưa nén, htmx một mình là 50 KB.
- **Câu SQL** (`api/src/test/.../perf/`, đếm qua `DataSource`, in ở log của build): danh sách 8 câu (classic) hoặc 10 (workspace có rà nền) dù trang có 12 hay 50 dòng và dù có lọc (không N+1); trang một listing 12–13 (classic)
  hoặc 14 (listing cha) và **15 (listing con) ở chế độ workspace có rà nền: đúng ngưỡng**, từ 16 trước khi `ConsoleAccountRoles.account` nhớ kết quả trong một request. **Trang chủ gửi 25 câu (28 ở chế độ workspace có rà nền):
  vượt 15.** Lý do là báo cáo sức khỏe 8 tuần (14 câu gộp). Với `LISTING_GUARD_CONSOLE_HOME_CACHE_TTL=30s` lần mở thứ hai trong 30 giây gửi 7 câu (test giữ ≤ 15). Mặc định là `0s`.
- Số đo `history` có lần p95 1,4 s ở một lần đo đầu (p50 ~110 ms): một lần dừng của JVM hoặc của PostgreSQL trên máy đo, chỉ thấy ở lần đầu của mỗi bản build; chưa tìm nguyên nhân, trang này không thuộc ngân sách.

### Project và vai trò (ADR-066): số đo (2026-11-28, cùng dữ liệu 100.000 listing, 30 tài khoản, 20 lần mỗi trang, p50 / p95 ms)

Cùng bản build, hai lần chạy: cờ `LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED` tắt, rồi bật (lần bật đầu chuyển 30 tài khoản vào project "Mặc định"). Chạy bằng `scripts/seed-perf-data.sh` và `scripts/measure-console-pages.sh` như trên,
bằng người dùng ADMIN (thấy mọi project: bộ lọc project có mặt trong câu SQL).

| Trang | Cờ tắt | Cờ bật | Ngân sách |
| --- | --- | --- | --- |
| Trang chủ | 81 / 95 | 76 / 95 | < 800 |
| Danh sách (trang 1) | 149 / 174 | 147 / 174 | < 500 |
| Danh sách, tìm "amber mug" | 78 / 106 | 87 / 109 | < 500 |
| Danh sách, lọc trạng thái + sàn | 65 / 96 | 73 / 98 | < 500 |
| Danh sách, **trang cuối** | 384 / 425 | 398 / 422 | < 500 |
| Một listing | 27 / 39 | 32 / 40 | < 400 |
| Tài khoản bán và template (30 tài khoản), HTML | 74 / 94, 129 KB | 86 / 115, **148 KB** | không có (ngưỡng chung 150 KB) |

- **Đạt ngân sách, chênh lệch nằm trong nhiễu của máy đo (±20 ms).** Điều kiện project là một vị từ `a.project_id IN (…)` trên bảng tài khoản (30 hàng) đã nối sẵn; PostgreSQL cho cùng kế hoạch (`EXPLAIN ANALYZE`: 67 ms so với 65 ms ở trang đầu).
- **Một bài học đo: thiếu thống kê.** Ở lần đo đầu, ngay sau khi 30 tài khoản vừa được chuyển vào project và chưa có `ANALYZE`, danh sách lên 322 / 359 ms và trang cuối **922 ms (vượt 500)**; sau `ANALYZE workspace_account` cùng truy vấn
  về 140 / 169 ms và 372 / 432 ms. Vì vậy `ProjectMigration` chạy `ANALYZE workspace_account` ngay sau lần chuyển đầu (bảng ngắn, rẻ). Một bản triển khai thật có autovacuum sẽ tự làm việc này, nhưng không nên để lần mở đầu tiên chịu giá.
- **Trang tài khoản bán**: 129 KB lên 148 KB (mỗi tài khoản thêm dòng project, ô project và ô brand). Brand của mỗi tài khoản là một ô nhập chung **một** `<datalist>` cho cả project, không phải một danh sách trong từng tài khoản: bản đầu dùng `<select>` mỗi dòng
  ra 230 KB với 30 brand. Test `theBrandOfAnAccountIsTypedOrPicked…` giữ mức tăng mỗi tài khoản dưới 5 KB.
- **JavaScript**: danh sách 19 KB lên 20 KB truyền đi (thêm `auto-submit.js` của bộ chọn), dưới 30 KB.
- **Câu SQL** (`ConsoleProjectsQueryBudgetTest`, workspace + rà nền + project bật): danh sách 12 (10 khi tắt), listing cha 14 và **listing con 15 (đúng ngưỡng; 14 khi tắt)**, trang chủ 29 (28 khi tắt; giới hạn hiện có của test này là 32).
  Quyền của một request đọc bằng **một** câu (project, vai trò của người đó và cài đặt `export.permission`); listing và project của tài khoản đọc bằng một câu; hai câu "xuất lúc nào" và "cần xuất lại" của trang listing được gộp thành một
  (cũng giảm một câu khi cờ tắt: 13 và 14).
- Chưa đo: người dùng MEMBER có nhiều project trên 100.000 listing (vị từ có vài giá trị trong `IN`, cùng hình), nhiều trăm project.

### Trang listing hợp nhất (ADR-068)

Đo ngày 2026-11-29 trên cùng dữ liệu 100.000 listing (30 tài khoản, 20 lần mỗi trang sau 3 lần làm nóng, gzip bật, p50 / p95 ms), chế độ workspace có rà nền và `LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED=true`, người dùng ADMIN.
Hai cấu hình: **projects và hồ sơ rule bật** (nặng nhất: bộ lọc project và hồ sơ trong câu SQL; lần bật đầu chuyển 30 tài khoản vào project "Mặc định") và projects tắt. Listing Etsy của bộ dữ liệu là trang mới; listing Amazon cha/con
giữ trang cũ (dòng "workspace-listing"). "Từ danh sách" là `?nav=1&marketplace=ETSY` (Trước/Tiếp trong 33.000 listing Etsy), "cả danh sách" là `?nav=1` không lọc (100.000 listing).

| Trang | Projects + hồ sơ bật | Projects tắt | Ngân sách |
| --- | --- | --- | --- |
| Listing Etsy (trang mới) | 35 / 39 | 58 / 66 | < 400 |
| Listing Etsy từ danh sách đã lọc (Trước/Tiếp) | 70 / 89 | 118 / 175 | < 400 |
| Listing Etsy từ cả danh sách 100.000 (Trước/Tiếp) | 134 / 181 | 147 / 170 | < 400 |
| Listing Amazon cha/con (trang cũ, để so) | 30 / 40 | 61 / 78 | < 400 |
| Danh sách (trang 1) | 145 / 180 | 163 / 207 | < 500 |

- **HTML** 22–23 KB (nén 5 KB). **JavaScript truyền đi 23 KB** (htmx 17 KB nén, `editor.js`, `clipboard.js`, `unsaved-changes.js`, `shortcuts.js`, `dialog.js`, `listing-page.js`), dưới 30 KB.
- **Câu SQL** (`ConsoleListingPageQueryBudgetTest`, projects + hồ sơ + rà nền bật): listing không có phát hiện **12**, có phát hiện **14**, mở từ danh sách (Trước/Tiếp, một câu cho cả hai đầu) **15**: đúng ngưỡng 15. Đạt được bằng:
  đọc kết quả rà và phát hiện **một** câu (`AuditStore.auditAndFindings`), hồ sơ **một** câu (`RuleProfiles.viewForDisplay`, không allowlist), cổng không đọc lại kết quả (`ListingStatusService.verdictOf`), template mới nhất đọc một lần,
  bộ lọc project lấy từ địa chỉ (danh sách ghi `project=` vào liên kết) thay vì đọc project nhớ lần cuối. Lịch sử ở tab riêng (trang `…/history`), không đọc ở trang này.
- **Trước/Tiếp** là hai truy vấn khoá (`UNION ALL` của một câu): `ORDER BY` theo đúng thứ tự của danh sách và so sánh dòng `(sàn, tên tài khoản, id tài khoản, họ, cha trước, SKU)`; trên 100.000 listing thêm khoảng 100 ms
  (p50 134 so với 35 ms).
- **Kiểm thử một listing** (`ListingPageDraftCheckBenchmarkIntegrationTest`, `LG_RUN_PERF=1`; từ chữ gõ đến kết quả, gồm quyền, dựng nội dung, rule, so bản gốc và quét trademark; catalog tổng hợp 50.000 nhãn là từ phát âm được bịa, trong PostgreSQL
  có chỉ mục trigram và đã `ANALYZE`; 35 lần đo sau 5 lần làm nóng; chữ có 2 nhãn của catalog, một nhãn viết hoa kèm dấu chấm than):

  | Nhãn trong catalog | p50 | p95 | Ngân sách |
  | --- | --- | --- | --- |
  | 50.000 | **153 ms** | **202 ms** | p95 < 1 s |

  **Một phát hiện của lần đo**: trước khi sửa, cùng bài đo cho p50 2,9 s, p95 3,6 s ở 50.000 nhãn (và 1,2 / 1,5 s ở 20.000). Lượt chạy đầu nhanh (123 ms) rồi chậm hẳn từ lượt thứ mười: driver PostgreSQL chuyển câu thành câu chuẩn bị ở server sau lần chạy
  thứ năm, và PostgreSQL giữ kế hoạch **chung** không biết một trigram hiếm đến đâu, nên tra cứu thành quét catalog. Với `?prepareThreshold=0` ở URL JDBC cùng bài đo cho 65 / 96 ms, xác nhận nguyên nhân. `PostgresTrademarkCatalog.fuzzyCandidates` giờ đặt
  `plan_cache_mode = force_custom_plan` **cục bộ trong giao dịch của nó** (như ngưỡng trigram); kết quả truy vấn không đổi (`PostgresTrademarkCatalogContractTest` chạy cùng một câu mười hai lần và đòi cùng kết quả). Rà nền và `/checks` dùng cùng truy vấn,
  nên cũng hưởng. Catalog thật 1,2 triệu nhãn của HappyC **chưa đo** bằng cách này.
- Lệnh đo lại: `scripts/measure-console-pages.sh` (như trên, có thêm các dòng `workspace-listing-etsy*`); `LG_RUN_PERF=1 LG_PERF_MARKS=50000 ./mvnw -B -pl api test -Dtest=ListingPageDraftCheckBenchmarkIntegrationTest`.
- **Chưa đo**: Oracle A1 qua Cloudflare Tunnel; catalog thật; listing có hàng chục phát hiện hoặc 65 listing một lần cho F-1 (chỉ kiểm 65 bản của một listing có giữ 65 lượt chạy trong một lượt gọi, chưa đo thời gian).

### Bộ sản phẩm Amazon (ADR-069)

Cùng máy, cùng dữ liệu tổng hợp (100.000 listing, 30 tài khoản) cộng một bộ lớn của seed (`PERF-BIG-P`: parent + 65 child, mỗi child có title, 5 bullet, mô tả, từ khoá, giá, số lượng, màu, size). Console ở chế độ workspace, có rà nền,
`LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED=true`. 20 lần mỗi trang sau 3 lần khởi động, `scripts/measure-console-pages.sh`. p50 / p95 ms:

| Trang | p50 | p95 | HTML (KB) | HTML nén (KB) | JS nén (KB) | Ngân sách |
| --- | --- | --- | --- | --- | --- | --- |
| Danh sách theo bộ (mặc định, 100.000 listing) | 355 | 448 | 138 | 11 | 19 | < 500 ms: đạt |
| Danh sách theo bộ, trang cuối | 359 | 390 | 58 | 8 | 19 | < 500 ms: đạt |
| Danh sách theo bộ, tìm theo chữ | 175 | 233 | 139 | 11 | 19 | đạt |
| Danh sách theo bộ, tìm theo SKU của một child (trả về bộ) | 61 | 83 | 24 | 6 | 19 | đạt |
| Danh sách theo từng dòng (kiểu cũ, cờ bật) | 158 | 203 | 85 | 9 | 19 | đạt |
| **Trang bộ 65 child** | 102 | **138** | **416** | 22 | 21 | **< 600 ms: đạt**; HTML vượt 150 KB |

- **Câu SQL** (`ConsoleFamilyQueryBudgetTest`, bộ 65 child, projects + hồ sơ rule + rà nền bật): trang bộ **14** (không đổi giữa 3 và 65 child, có và không có phát hiện: tải theo lô), danh sách theo bộ **13**, các dòng child của một bộ
  **8**. Trang bộ đạt ngân sách (≤ 15) nhờ: listing của bộ một câu (đọc cả parent lẫn child, không hỏi riêng "có phải bộ không"), kết quả rà và phát hiện của mọi thành viên **một câu** (`AuditStore.auditsAndFindings`), cổng của cả bộ từ dữ liệu đã đọc
  (`ListingStatusService.verdictsRead`, thêm một câu lý do chỉ khi có listing bị chặn), "cần xuất lại" chỉ hỏi khi bộ có listing đã xuất, email đọc một lần.
- **Danh sách theo bộ**: lần đo đầu cho 587 ms p95 vì đếm bộ và lấy trang là hai lần gom 100.000 dòng; số đếm nay đi cùng trang (hàm cửa sổ), còn **448 ms p95**. Gần ngân sách: máy thật chậm hơn thì phần này là phần đầu tiên vượt. Gom nhóm
  buộc đọc mọi dòng của bộ lọc; chỉ mục theo biểu thức `COALESCE(parent_sku, sku)` thử và **không** được bộ lập kế hoạch dùng, nên không thêm.
- **HTML của trang bộ vượt 150 KB** (416 KB, 22 KB nén): 66 dòng × 14 cột, riêng chữ của seed đã khoảng 130 KB và mỗi ô là một ô nhập. Truyền đi (nén) chỉ 22 KB. Phần nặng thêm (panel phát hiện của dòng) tải khi mở; ô "Mở" của cột dài do script thêm
  chứ không in ở mỗi ô (tiết kiệm khoảng 60 KB). Không đạt ngân sách HTML: ghi ở đây, không che.
- **Chưa đo**: Oracle A1 qua Cloudflare Tunnel; trang bộ khi 65 child đều có nhiều phát hiện (kiểm thử toàn bộ 66 dòng cùng lúc: `DraftChecker` đo ở ADR-068 cho một listing); trình duyệt thật với 66 dòng (thời gian dựng DOM).

### Bộ sản phẩm Amazon (ADR-070: thêm child, xuất theo bộ)

Cùng máy, cùng dữ liệu tổng hợp như mục ADR-069 nhưng seed bằng `scripts/seed-perf-data.sh --exported` (100.066 listing; listing đã xuất hoặc live được đánh dấu đã xuất, một trong năm đã đổi từ đó; bộ `PERF-BIG-P` 65 child đã xuất với 10 child đổi,
5 child mới thêm và 3 child ngừng), Console ở chế độ workspace có rà nền, cờ `LISTING_GUARD_WORKSPACE_FAMILIES_VARIATIONS_ENABLED=true`. 20 lần mỗi trang sau 3 lần khởi động, `scripts/measure-console-pages.sh` (có thêm hai dòng
`workspace-changes` và `workspace-family-export-dialog-65`). p50 / p95 ms:

| Trang | p50 | p95 | HTML (KB) | HTML nén (KB) | JS nén (KB) | Ngân sách |
| --- | --- | --- | --- | --- | --- | --- |
| **Thay đổi chưa xuất** `/console/workspace/changes` | 226 | **255** | 71 | 8 | 21 | **< 500 ms: đạt** |
| **Hộp thoại xuất** của bộ 65 child | 42 | **45** | 34 | 5 | 19 | **< 1 s: đạt** |
| Trang bộ 65 child (cờ bật) | 58 | 79 | 292 | 14 | 20 | < 600 ms: đạt; HTML vượt 150 KB như ở ADR-069 |
| Danh sách theo bộ / theo từng dòng | 234 / 132 | 264 / 156 | 141 / 90 | 11 / 9 | 20 | đạt (không đổi so với ADR-069) |

- **Câu SQL** (`ConsoleVariationsQueryBudgetTest`, bộ 65 child đã xuất, 1 hoặc 40 child đổi, cùng thêm 5 và ngừng 3): màn Thay đổi chưa xuất **9** (đếm theo bộ bằng một câu gom nhóm, không phụ thuộc số bộ trong trang; diff của từng bộ chỉ đọc khi mở hàng),
  hộp thoại xuất **17**, trang bộ **16**. Số câu **không đổi** giữa 1 và 40 child đổi (không N+1).
- **Hai chỗ vượt 15, nói rõ**: trang bộ có thêm **hai** câu so với ADR-069 khi cờ bật (dấu của các thành viên: mới, đổi, ngừng; và hai mẫu SKU của project), nên 16 chứ không phải 14. "Cần xuất lại" của trang lấy từ chính các dấu đó nên không tốn câu riêng.
  Hộp thoại xuất (một mảnh htmx, không có thanh menu) đọc bộ, tài khoản, dấu, kết quả rà, cổng và template **một lần cho kế hoạch** rồi xem trước bản xuất đọc lại listing, rà soát và cổng của chính nó (`WorkspaceExports.preview`): 17. Lần đo đầu cho **29**
  vì lần nhìn đầu tính kế hoạch hai lần (một lần để đếm phạm vi, một lần cho phạm vi đã chọn); nay chỉ tính lại khi không có gì chưa xuất. Gộp thêm cần đổi `WorkspaceExports.preview` để nhận dữ liệu đã đọc: chưa làm, ghi ở Roadmap.
- **Chưa đo**: Oracle A1 qua Cloudflare Tunnel; xuất thật một bộ 65 child ra tệp `.xlsm` (thời gian ghi tệp; `workspace roundtrip --simulate-changed` kiểm đúng các dòng nhưng không đo giờ); màn Thay đổi chưa xuất khi mở diff của cả trăm bộ cùng lúc (mỗi diff tải khi mở một hàng).

### Windows + Docker Desktop: số đo ngày 2026-11-30

Đo lại trên một máy khác máy của các mục trên, bù cho F-1 (ADR-069), F-2 (ADR-070) và T-1 (ADR-071), là các phiên không có Docker. Mã: `main` tại `7a5c1e8`.

| Cấu hình | Giá trị |
| --- | --- |
| CPU, RAM | Intel Core i5-11400 (6 nhân, 12 luồng), 31,8 GB |
| Hệ điều hành | Windows 11 Pro 10.0.26200 |
| Docker Desktop | 29.9.3; cấp cho Docker 12 CPU và 9,7 GiB RAM |
| Ứng dụng | JVM Temurin 21.0.12 chạy **trên Windows** (không trong container), profile `dev`, `SERVER_ADDRESS=127.0.0.1` |
| Database | container `pgvector/pgvector:pg16` (PostgreSQL 16.15) trên cùng máy |
| Dữ liệu | `scripts/seed-perf-data.sh --exported`: 100.066 listing, 30 tài khoản bán, 20.000 lượt kiểm |
| Cờ | chế độ workspace, rà nền bật nhưng không tự chạy lúc đo, project, hồ sơ rule, trang listing, bộ sản phẩm, thêm child, yêu cầu template |
| Người đo | `perf-admin` với vai trò **OWNER** (xem trang và sửa được), qua `http://127.0.0.1` |

Hai lượt, mỗi lượt 20 lần mỗi trang sau 3 lần làm nóng, gzip bật, `time_starttransfer`. Số dòng kết quả rà không đổi trong lúc đo; log server không có dòng `ERROR`.

| Trang | Lượt 1 p50 / p95 | Lượt 2 p50 / p95 | HTML (KB) | HTML nén (KB) | JS nén (KB) | Ngân sách p95 |
| --- | --- | --- | --- | --- | --- | --- |
| Trang chủ | 217 / 236 | 204 / 229 | 28 | 5 | 1 | < 800: đạt |
| Danh sách (mặc định, theo bộ) | 289 / 330 | 301 / 346 | 144 | 12 | 20 | < 500: đạt |
| Danh sách theo bộ (`view=family`) | 276 / 300 | 298 / 325 | 144 | 12 | 20 | < 500: đạt |
| Danh sách mặc định, trang cuối | 392 / 410 | 408 / 437 | 61 | 8 | 20 | < 500: đạt |
| Danh sách theo bộ, tìm "amber mug" | 117 / 145 | 113 / 134 | 145 | 12 | 20 | < 500: đạt |
| Danh sách theo bộ, tìm SKU của một child | 45 / 61 | 42 / 66 | 26 | 6 | 20 | < 500: đạt |
| Danh sách, lọc trạng thái và sàn | 148 / 194 | 140 / 156 | 147 | 12 | 20 | < 500: đạt |
| Danh sách theo từng dòng | 130 / 151 | 132 / 158 | 91 | 10 | 20 | < 500: đạt |
| Trang bộ `PERF-BIG-P` (65 child) | 112 / 144 | 100 / 154 | **433** | 23 | 20 | < 600: đạt; **HTML vượt 150 KB** |
| Thay đổi chưa xuất | 194 / 211 | 201 / 218 | 73 | 8 | 21 | < 500: đạt |
| Hộp thoại xuất, bộ 65 child | 47 / 73 | 43 / 68 | 35 | 5 | 19 | < 1000: đạt |
| Tab Yêu cầu của template | 58 / 75 | 54 / 77 | 35 | 6 | 19 | không có ngân sách riêng |
| Trang listing đơn (Etsy) | 44 / 63 | 40 / 54 | 24 | 5 | 23 | < 400: đạt |
| Trang listing đơn, từ danh sách đã lọc | 91 / 137 | 83 / 104 | 25 | 5 | 23 | < 400: đạt |
| Trang listing đơn, từ cả danh sách | 150 / 165 | 154 / 162 | 25 | 5 | 23 | < 400: đạt |
| Tài khoản bán và template (30 tài khoản) | 124 / 150 | 118 / 150 | **157** | 10 | 2 | không có; **HTML vượt 150 KB** |
| Thống kê | 61 / 76 | 60 / 76 | 18 | 4 | 1 | không có |
| Khoá API | 35 / 54 | 30 / 42 | 15 | 3 | 2 | không có |

- **Mọi trang có ngân sách thời gian đều đạt.** Trang gần ngưỡng nhất là trang cuối của danh sách (p95 410 và 437 ms so với 500). JavaScript của các trang đã đo đều dưới 30 KB truyền đi.
- **Hai trang vượt 150 KB HTML.** Trang bộ 65 child 433 KB (nén 23 KB), cùng nguyên nhân đã ghi ở ADR-069. Trang tài khoản bán 157 KB: ở ADR-066 là 148 KB khi bật project; nay đã qua ngưỡng.
- Danh sách mặc định và các dạng theo bộ có HTML 144–147 KB, còn cách ngưỡng vài KB.
- **Đọc template 4.925 KB, 150 cột** (ADR-071, ngân sách < 3 s): **1,9 s và 2,2 s** (hai lần chạy `TemplateRequirementsMeasureTest`, mỗi lần lấy tốt nhất của 3). Đo trong **container Linux** trên máy này, vì trên Windows test hỏng ở lỗi quyền POSIX của `XlsxReader`.
- **Số câu SQL**: không đo lại bằng script này; các test đếm câu (`Console*QueryBudgetTest`) đều qua trong lượt `verify` đầy đủ cùng ngày, với Testcontainers.
- **Hai lần đo bị loại.** (1) Qua `http://localhost` khi server chỉ nghe IPv4, mỗi request cộng khoảng 210 ms thời gian kết nối. (2) Với `perf-admin` chưa có vai trò OWNER, trang bộ được dựng ở chế độ chỉ đọc (HTML 296 KB thay vì 433 KB).
- **Chưa đo**: Oracle A1 qua Cloudflare Tunnel; dữ liệu thật; thời gian vẽ trong trình duyệt; trang Hồ sơ rule; tab Yêu cầu của template với template đọc từ file thật (template của seed không có file Excel); trang chi tiết cũ của listing Amazon cha/con (khi cờ bộ sản phẩm bật, địa chỉ đó trả 302 sang trang bộ, nên hai dòng `workspace-listing` và `workspace-listing-from-list` của script chỉ đo lần chuyển hướng).

Cách đo: [docs/testing.md](testing.md#máy-windows--docker-desktop).

### Luồng duyệt (ADR-072)

Đo ngày 2026-11-30, cùng máy và cách đo của mục Windows ở trên; `scripts/seed-perf-data.sh --exported`, thêm 121 lượt chờ duyệt (bộ `PERF-BIG-P` 65 child, trong đó 20 child đã duyệt rồi đổi, và 120 listing Etsy), mọi cờ bật, `review.required` mặc định. 20 lần mỗi trang, trên bản build cuối của PR.

| Trang | p50 / p95 (ms) | HTML / nén (KB) | JS nén (KB) | Ngân sách |
| --- | --- | --- | --- | --- |
| Hàng đợi duyệt | 72 / 91 | 93 / 11 | 7 | < 500: đạt |
| Trang duyệt bộ 65 child | 128 / 159 | 741 / 39 | 5 | < 700: đạt; HTML vượt 150 KB |
| Danh sách theo bộ | 286 / 303 | 147 / 12 | 21 | < 500: đạt |
| Danh sách theo bộ có lọc | 155 / 175 | 150 / 13 | 21 | < 500: đạt; HTML vượt 150 KB khoảng 0,4 KB |
| Danh sách mặc định, trang cuối | 415 / 447 | 65 / 9 | 21 | < 500: đạt, sát ngưỡng |
| Trang bộ 65 child | 119 / 156 | 433 / 24 | 22 | < 600: đạt; HTML vượt 150 KB |
| Thay đổi chưa xuất | 202 / 215 | 76 / 9 | 21 | < 500: đạt |
| Hộp thoại xuất bộ 65 child | 63 / 86 | 38 / 5 | 19 | < 1000: đạt |
| Trang listing Etsy | 52 / 68 | 26 / 6 | 24 | < 400: đạt |

- Danh sách theo bộ có lọc: tắt duyệt là 151.342 byte (dưới ngưỡng 153.600), bật duyệt là 154.001 byte. Phần thêm 2,7 KB là hộp thoại xác nhận gửi duyệt (khoảng 1,4 KB, chuẩn giao diện yêu cầu), hai mục menu, ba lựa chọn trạng thái và hai script.

- Mốc `main` cùng ngày, cùng database trước khi thêm lượt chờ: danh sách theo bộ p95 286, trang cuối 438, trang bộ 146. Lần đo đầu của nhánh cho danh sách theo bộ p95 **512** (vượt): câu đếm dòng đã duyệt dùng một `JOIN` với `OR`; tách hai nhánh theo index còn 360.
- Số câu SQL: hàng đợi 9; trang duyệt 15 (16 khi có góp ý, hơn ngân sách một); trang bộ 15; hộp thoại xuất 18.
- **HTML quá 150 KB**: trang duyệt in mọi ô của mọi dòng chờ; trang bộ 433 KB (nén 24 KB). Với trang bộ, riêng chữ trong các ô của dữ liệu seed đã khoảng 158 KB, nên bớt markup không đưa được xuống dưới ngân sách; muốn đạt phải phân trang lưới hoặc tải chữ dài khi mở (đổi cách dùng, mất form thường khi không có script). Chưa làm, chờ quyết định. Trang tài khoản bán 157 KB như số đo trước.
- **Nợ T-1 (ENV-0)**: tab "Yêu cầu của template" p95 61–68 ms, 35–36 KB, trong ngân sách; thêm chỉ báo đang tải cho bộ lọc. Trang bộ của project có mẫu SKU từng tốn thêm một câu SQL mỗi child (test ngân sách không đặt mẫu nên không thấy); đã sửa, còn 15 câu.

### Hàng đợi và sửa hàng loạt (ADR-073)

Đo ngày 2026-11-30 trên máy phát triển Windows 11 (jar chạy trên host, PostgreSQL `pgvector/pg16` trong Docker, localhost), dữ liệu `scripts/seed-perf-data.sh --exported --queue` vào một database mới: 100.066 listing, 80.188 kết quả rà, khoảng 22.000 phát hiện ở hai project. `scripts/measure-console-pages.sh`, 20 lần mỗi trang sau 3 lần làm nóng.

| Trang | p50 | p95 | Ngân sách |
| --- | --- | --- | --- |
| Việc cần làm, mọi project (`scope=all`) | 449 ms | **487 ms** | < 500 ms |
| Việc cần làm, lọc một mức | 372 ms | 447 ms | < 500 ms |
| Việc cần làm, của tôi | 360 ms | 391 ms | < 500 ms |
| Số cạnh menu (đã giữ trong 60 s) | 8 ms | 25 ms | |

- Lần đo đầu của hàng đợi là p95 **1.692 ms** (vượt). Trong đó khoảng 800 ms là PostgreSQL biên dịch JIT cho câu gom, vì hai truy vấn con tương quan đẩy chi phí ước tính lên 626.000. Đã bỏ truy vấn con tương quan, cho câu trả về số đã cộng sẵn, chạy song song câu đọc bộ của luồng duyệt, và đọc "rà lần cuối" qua index.
- Biên còn lại hẹp: 13 ms ở trang chậm nhất. Chưa đo trên Oracle A1.
- Lần tính số cạnh menu đầu tiên của một người (chưa giữ) tốn tương đương một lần tính hàng đợi.
- Số câu SQL (`QueueWorkspaceModeIntegrationTest`): lead 14, seller 15, không tăng khi từ 1 lên 6 bộ; trong đó 1 câu chạy trên thread riêng mà bộ đếm của test không thấy, nên test chặn ở 14 trên thread của request. Danh sách bộ của một nhóm: 9.
- **Xem trước 2.000 listing** (955 bộ), 4 lần: 7,0 / 4,7 / 4,8 / 5,0 s (ngân sách < 10 s); request bắt đầu trả lời sau 2,1–2,3 s rồi hiện tiến độ; request khác trong lúc đó chậm nhất 0,36 s; số listing và tổng version không đổi (không ghi gì).
- **Áp dụng** lượt đó, 1 lần: 2.000 dòng, 955 bộ, **53 s**, đồng bộ trong request. Không có ngân sách; xem ADR-073 "Chưa làm". Hoàn tác lượt lớn **chưa đo** (dữ liệu đo không có lịch sử).
- Trang kết quả của lượt đó từng nặng 1.112 KB (in cả 2.000 dòng); đã phân trang 50 dòng (chưa đo lại kích thước sau khi phân trang).
- `seed-perf-data.sh --replace` trên database đã có 100.000 listing chạy hơn 10 phút ở bước xoá (đã dừng); hãy seed vào database mới.

### Bảng điều hành (ADR-074)

Đo ngày 2026-12-01, Windows + Docker Desktop, jar chạy trên máy, database trong container, 100.000 listing / 30 tài khoản (`scripts/seed-perf-data.sh --exported --queue --dashboards`: thêm 6.000 lượt duyệt, 3.000 lượt xuất, 3.000 rủi ro mới, 2.000 phản hồi trong 90 ngày; 2 project), 20 lần mỗi trang sau khi làm nóng, hai lượt (p50 và p95 của lượt 1, p95 của lượt 2; ms). Ngân sách p95 800 ms.

| Trang | p50 | p95 | p95 lượt 2 | HTML | JavaScript (nén) |
| --- | --- | --- | --- | --- | --- |
| Bảng điều hành, 30 ngày | 85 | 93 | 98 | 125 KB | 20 KB |
| Bảng điều hành, 90 ngày | 99 | 118 | 102 | 125 KB | 20 KB |
| Bảng project | 74 | 97 | 87 | 113 KB | 20 KB |
| Báo cáo, 90 ngày | 93 | 117 | 107 | 106 KB | 4 KB |

- Số câu SQL: tối đa 15 một trang (`DashboardPagesIntegrationTest`); trang không đọc bảng listing.
- **Đếm lại toàn bộ** (khởi động và mỗi 15 phút, luồng nền): 30 tài khoản 6,96 s lần đầu, 4,69 s lần sau. Bảng đếm khoảng 20.700 dòng. Thời gian trang **trong lúc đang đếm chưa đo**.
- Cỡ HTML đo trước khi thêm giới hạn 12 thay đổi và 15 tài khoản template, với 2 project. Mỗi project thêm khoảng 10 KB: **chưa đo** với 4 project trở lên.

### Chưa đo

- Oracle A1 (2 OCPU, 12 GB) qua Cloudflare Tunnel: mọi số ở trên là localhost, nên thiếu độ trễ mạng và thiếu CPU của ARM. Lệnh đo ở trên chạy được trên A1 với `--url http://localhost:<port>` từ chính máy đó.
- Dữ liệu thật của HappyC (kích thước `title`, số cột trong `data`, số lượt kiểm thực): dữ liệu tổng hợp có tiêu đề ~40 ký tự và `data` hai khoá.
- Bộ nhớ của JVM khi 30 người dùng cùng mở danh sách; bộ đệm trang chủ (`home-cache-ttl`) chưa chạy ở tải thật.
- Trình duyệt thật đo thời gian vẽ (LCP, INP): chưa có. Ngân sách ở đây chỉ là phía server, kích thước và số câu SQL.

### Hồ sơ rule theo project (ADR-067)

Số câu SQL của một request (đếm bằng `api/src/test/.../perf/`, trạng thái ổn định sau một request khởi động), cờ `LISTING_GUARD_WORKSPACE_RULE_PROFILES_ENABLED` bật cùng project và rà nền (`ConsoleRuleProfilesQueryBudgetTest`), so với cờ hồ sơ tắt (`ConsoleProjectsQueryBudgetTest`):

| Trang | Hồ sơ tắt | Hồ sơ bật | Ngân sách |
| --- | --- | --- | --- |
| Trang chủ `/console` | 31 | 31 | giới hạn hiện có 32 |
| Danh sách `/console/workspace` (100–5.000 listing, lọc hay không) | 12 | 12 | 15 |
| Trang listing (cha / con) | 14 / 15 | 14 / 15 | 15 |
| **Hồ sơ rule** `/console/rule-profile` (trang mới) | — | 13 (không đổi khi thêm 100 phản hồi và 12 dòng lịch sử) | 20 (test) |

Các listing của fixture chưa có finding, nên trang listing chưa đọc hồ sơ; với một listing có finding, trang đọc thêm 3 câu (version, mức, allowlist) và vẫn ≤ 15 trong các ca đã chạy (trang chi tiết có 3 finding: kiểm bằng tay trong `RuleProfileConsoleIntegrationTest`, **chưa đo bằng bộ đếm**).
**Chưa đo**: p95 thời gian của trang Hồ sơ rule và của trang listing trên 100.000 listing (`scripts/seed-perf-data.sh`, `scripts/measure-console-pages.sh` cần một server chạy lâu; không làm trong phiên này), và chi phí rà lại toàn bộ khi bật cờ lần đầu.

## UI-8: đo lại toàn bộ trang (ADR-075), ngày 2026-12-01

Windows 11 + Docker Desktop theo [testing.md](testing.md#máy-windows--docker-desktop): 100.000 listing tổng hợp (`seed-perf-data.sh --exported --queue --dashboards`), rà nền không tự chạy, `scripts/measure-console-pages.sh --runs 20`, qua `127.0.0.1`.
Nhánh được đo hai lần. `main` (`d3a21ba6`) được đo một lần, trên **cùng** cơ sở dữ liệu, sau đó. p95 tính bằng ms; HTML và JS (đã nén) bằng KB.

| Trang | main p95 | nhánh p95 lần 1 / lần 2 | HTML main / nhánh | JS main / nhánh | Ngân sách |
| --- | --- | --- | --- | --- | --- |
| Kho, theo bộ | 399 | 372 / 365 | 146 / 148 | 23 / 25 | p95 < 500, đạt |
| Kho, có lọc | 215 | 176 / 163 | 150 / 151 | 23 / 25 | p95 đạt; HTML > 150 trên cả hai |
| Kho, trang sâu | 487 | 450 / 431 | 65 / 66 | 23 / 25 | đạt |
| Trang listing Etsy | 89 | 49 / 53 | 27 / 29 | 26 / 28 | < 400, đạt |
| Trang bộ 65 child | 260 | 162 / 176 | 437 / 438 | 24 / 26 | < 600, đạt; HTML > 150 trên cả hai |
| Trang duyệt 65 child | 183 | 206 / 175 | 721 / 722 | 23 / 25 | < 700, đạt; HTML > 150 trên cả hai |
| Việc cần làm | 597 | 654 / 500 | 95 / 97 | 20 / 22 | **không đạt < 500 ở cả main và nhánh** |
| Việc cần làm, một cấp | 569 | 476 / 407 | 34 / 37 | 20 / 22 | nhánh đạt |
| Bảng điều hành | 119 | 84 / 98 | 114 / 115 | 20 / 23 | < 800, đạt |
| Tài khoản & template | 223 | 158 / 124 | 157 / 158 | 3 / 6 | HTML > 150 trên cả hai |
| Hàng đợi duyệt | 72 | 44 / 31 | 20 / 21 | 9 / 11 | đạt |
| Thay đổi chưa xuất | 267 | 212 / 245 | 77 / 79 | 23 / 25 | đạt |

- Phần PR này thêm trên mỗi trang: khoảng 1–2 KB HTML (hộp tìm nhanh) và 2–3 KB JavaScript đã nén (`palette.js`). Trang nặng JS nhất 28 KB (< 30 KB). Không trang nào vượt thêm một ngân sách so với `main`.
- Số câu SQL do `api/src/test/.../perf/` giữ; các test đó qua. Menu theo vai trò đọc từ grant của request.
- Chênh lệch thời gian giữa hai bản nằm trong dao động của máy (một máy, bộ nhớ đệm nóng, đo nối tiếp); không coi là cải thiện.
- Hàng `home` của script đo `/console`: trên nhánh, chủ sở hữu được chuyển sang Bảng điều hành (302), nên số của trang chủ không đo được bằng hàng này.
- Hàng đợi và các trang HTML > 150 KB là nợ có từ trước (ADR-069, ADR-072, ADR-073).

**Tìm nhanh** (`GET /console/workspace/search`, 20 lượt mỗi câu sau 3 lượt làm nóng, đo từ trình duyệt trên cùng máy, chủ sở hữu thấy cả 100.000 listing), ngân sách p95 < 300 ms:

| Câu tìm | p50 | p95 |
| --- | --- | --- |
| SKU của một bộ | 12 | 14 |
| một SKU | 12 | 15 |
| tiền tố mọi SKU đều có | 182 | 202 |
| hai chữ có trong nhiều tiêu đề (`Synthetic Amber`) | 45 | 51 |
| hai ký tự (không dùng được chỉ mục trigram) | 173 | 179 |
| không có kết quả | 8–9 | 9–10 |

## AI sidecar (ADR-081): đo ngày 2026-12-03

Dịch vụ tuỳ chọn của [ai-sidecar/](../ai-sidecar/README.md), profile `ai`, mặc định tắt. Đo trên máy phát triển amd64 (Windows 11,
Docker Desktop, 12 CPU, VM 9,7 GiB), container giới hạn 3 GB, `AI_SIDECAR_THREADS=2`, chạy với `--network none`. Dữ liệu đo là
ảnh và chữ tự tạo ([measure.py](../ai-sidecar/measure.py)). **Không phải số của VPS đích**, và không nói gì về độ chính xác OCR.

| Chỉ tiêu | Số đo | Đích ADR-081 |
| --- | --- | --- |
| Image (`docker images`, kích thước trên đĩa; nội dung nén 923 MB) | 3,96 GB: gói Python 2,57 GB, model 105 MB, gói hệ điều hành 219 MB, nền Python | ≤ 4 GB (còn rất ít chỗ) |
| Từ lúc chạy tới khi cả hai model sẵn sàng | 17 s | |
| RAM sau khi nạp model | 523 MiB (đỉnh cgroup) | |
| RAM đỉnh sau 10 lượt OCR 1200×1200 và các lượt embed | 945 MiB | |
| RAM đỉnh sau thêm ảnh 3000×3000, 5000×5000 (25 megapixel) và 64 chữ dài 8.000 ký tự | 1,78 GiB; không lần nào bị OOM | `mem_limit` 3 GB |
| OCR ảnh 1200×1200, 5 dòng chữ (10 lượt) | trung vị 3,3–4,4 s; lượt đầu 4,5–6,4 s | hạn 30 s |
| OCR ảnh 3000×3000 · 5000×5000 | 2,2 s · 2,3 s (một lượt mỗi cỡ) | hạn 30 s |
| Embed 1 · 16 · 64 chữ ngắn (10 lượt, trung vị) | 19–25 ms · 62–71 ms · 252–258 ms | hạn 10 s |
| Embed 64 chữ 8.000 ký tự | 2,8–3,6 s | hạn 10 s |

Dò dòng chữ chạy trên bản thu nhỏ có cạnh dài tối đa 2048 px (chữ được đọc từ ảnh gốc). Không giới hạn thì ảnh 5000×5000 dùng hết
3 GB và mất 16 s. Chỉ một ảnh được đọc một lúc.

Chưa đo: arm64; máy 8 GB chạy cùng API và PostgreSQL; nhiều người gọi cùng lúc; thời gian build image trên VPS (trên máy này pip tải
khoảng hai phút, xuất lớp khoảng ba phút rưỡi, với kho image nằm trên ổ ngoài hệ thống).

Bật trên VPS: `scripts/vps/trademark-setup.sh pictures on` ([ADR-116](adr/ADR-116-server-setup-of-the-trademark-check.md)), cần 12 GB RAM; máy nhỏ hơn dùng `designs on`, không có
sidecar ([ADR-128](adr/ADR-128-the-design-check-on-a-server-that-reads-no-pictures.md)). Khi có sidecar, `lg-update.sh` dựng lại sidecar
ở mỗi lần cập nhật. Làm tay: thêm `LISTING_GUARD_AI_SIDECAR_BASE_URL=http://ai-sidecar:8000` vào `.env`, rồi
`docker compose --profile prod --profile ai up -d --build ai-sidecar api`. Tắt: bỏ biến và dừng dịch vụ; không có dữ liệu để xoá
(sidecar không lưu gì). Sidecar tắt, chết, chậm hay trả sai thì tính năng dùng nó báo "Chưa bật" hoặc "Chưa sẵn sàng"; chưa có
trang nào dùng nó trong bản này.
