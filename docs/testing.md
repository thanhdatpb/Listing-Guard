# Running the tests

`./mvnw -B verify` runs everything. The integration tests of the `api` module need a PostgreSQL 16 with the pgvector extension.
CI (GitHub Actions) and a machine with Docker get it from Testcontainers, as before. A machine **without Docker** (a cloud session, a
locked-down box) can use a local PostgreSQL instead. The choice is made by one environment variable and nothing else changes.

## Without Docker: a local PostgreSQL

```bash
eval "$(scripts/test-db-local.sh)"          # installs postgresql-16 + pgvector with apt if missing, starts a cluster, makes a NEW database
./mvnw -B -pl api -am verify                # or any -Dtest=... run
scripts/test-db-local.sh --clean            # next run: also drops the databases of earlier runs (lg_test_*)
scripts/test-db-local.sh --stop             # stops the cluster
```

What the script does (`scripts/test-db-local.sh -h` for the options):

- installs `postgresql-16` and `postgresql-16-pgvector` with `apt-get` when they are missing (Ubuntu/Debian, needs root or `sudo`);
- creates **its own throwaway cluster** once (as the `postgres` user when run as root, else as you) in a directory that is not under
  `/tmp`, and starts it on `127.0.0.1:54329` (`LG_TEST_PGPORT`) with trust authentication, loopback only, `fsync` off and
  `max_connections=1500`. It is for tests, never for data you want to keep;
- creates a **new database for every run**, named `lg_test_<date>_<time>`, owned by a role `listingguard` that may create the
  `vector` extension (V1 does);
- prints three `export` lines on stdout (everything else goes to stderr, so the `eval` is safe):
  `LG_TEST_JDBC_URL`, `LG_TEST_JDBC_USER`, `LG_TEST_JDBC_PASSWORD`.

### How the tests use it

`TestcontainersConfig` checks `LG_TEST_JDBC_URL`:

- **set**: no container is started. The configuration gives the context the connection details of that database
  (`JdbcConnectionDetails`, the same hook `@ServiceConnection` uses), so the data source, Flyway and JPA take it **before any property
  and whatever the profiles are** (`dev`, `test`, ...). A `DynamicPropertyRegistrar` is not enough: in a context with a web server
  (`RANDOM_PORT`) Tomcat builds the filters, and so the data source, before that registrar has run, and the context falls back to
  `localhost:5432`;
- **not set**: the container starts exactly as before.

The Spring contexts are cached as before. The database needs pgvector. Decision: this is opt-in so that CI keeps the real image
(`pgvector/pgvector:pg16`); the variable is never set in CI.

## Without Docker: what still needs it

From a full run of `./mvnw -B -pl api -am verify` against a local PostgreSQL with pgvector (2026-11-27, 1,838 tests in `api`: 1 failure and 22 errors, all listed here):
everything passes except the tests below, which **were not changed**. Run them in CI or on a machine with Docker.

- **Tests that start their own container** (`new PostgreSQLContainer(...)` in the test, not `TestcontainersConfig`): `Migration*Test`
  (`Clients`, `HealthReportIndexes`, `ImageCheck`, `ListingEmbedding`, `PackIdentity`, `PackIdentityContract`, `PersonalizationScreening`, `Plans`,
  `ReviewCases`, `TrademarkCatalog`, `VariationCheck`), `AdminCommandsIntegrationTest`, `ApiKeysStartupTest`,
  `RulesetStartupConflictTest`, `NoEmbeddingProviderJobsTest`, `EvaluationJobsProfileTest`, `HealthReportJobProfileTest`,
  `BatchCheckJobProfileTest`, `TrademarkImportJobTest`, `TsdrStatusJobProfileTest`, `UsptoSyncJobProfileTest` and
  `UsptoConvertEndToEndIntegrationTest`. They fail with "Could not find a valid Docker environment".
- **A heap test that injects the container bean**: `TrademarkCatalogImporterHeapTest` (`@Autowired PostgreSQLContainer`; there is no
  such bean when the external database is used).
- **Tests that assume an empty database**: `ImageChecksDisabledIntegrationTest` counts every row of `image_check`, so it fails when an
  earlier test of the same run filled the table. It passes against a fresh database (run it alone, or with the other tests of its
  area), and with Testcontainers because the container is per run, not per class. Tests that count rows of a table of their own client
  are not affected.
- **Heap tests in `trademark-scanner`** (`UsptoCatalogConverterTest`, `CatalogImportStreamingTest`, one failure each in the fast
  command below): they depend on the JVM heap of the machine and fail here with no database at all.
- **`trademark-scanner`'s `JdbcIndexLoaderTest`** starts its own `pgvector/pgvector:pg16` container and loads a 400-mark
  index and an import-2 delta with added, removed and changed marks; without Docker it fails with "Could not find a valid Docker
  environment" like the container tests above. The module's other tests need no database.

## The fast command (no Docker, no database)

```bash
./mvnw -B -pl core,rule-engine,rag-analyzer,trademark-scanner,variation-checks,personalization-screening,image-checker,workspace-sheets,client,mcp-server,contract-tools,hf-convert verify
```

## Scripts of the server

```bash
bash scripts/vps/trademark-setup-test.sh     # also: measure-designs-test.sh, lg-update-test.sh, pilot-readiness-test.sh, trademark-readiness-test.sh
```

They use stand-ins for `docker` and `curl` and invented data, so they need neither Docker nor a network. They need Linux (`flock`, GNU tools); on Windows
run them in a Linux container with the repository mounted read-only. CI runs all of them.

## Browser tests

`WorkspaceBrowserIntegrationTest` and `WorkspaceEditorBrowserIntegrationTest` (and the other Console browser tests) start a server on a
random port and drive Chromium through Python Playwright. They are skipped unless `LG_RUN_WORKSPACE_BROWSER=1` (the Console ones have
their own variable). `LG_CHROMIUM_PATH` points at an installed Chromium when Playwright's own was not downloaded, `LG_WORKSPACE_PYTHON`
at the Python command. The command, the screenshots and the synthetic dataset are in [workspace.md](workspace.md#10-chụp-lại-ảnh).
Install Playwright in the session (`python3 -m pip install playwright pillow`), never into the repository.

## Projects, brands and project roles (ADR-066)

- `ProjectPermissionsTest` writes the matrix (role × operation) as a table, one cell each; `ProjectsConsoleIntegrationTest` runs the flag **on**: a seller sees only their project (list, search, detail, editor, history, export, watchlist,
  a project not allowed is a 404), an owner sees all and the picker remembers the choice, a reviewer never edits, the pages of the projects and who may open them, the menu, brands (unique in the project, one per Amazon account, the database
  refuses another project's brand), moving an account, moving a person's listings (preview, history), the move of a client that existed before the projects, the brand warning at import, both languages, the watchlist scope.
  `ProjectAuditIntegrationTest` (in `workspace/audit`) asserts in the database that a project's watchlist queues runs for that project's accounts only, and who gets the alert e-mail. `ProjectsDataIntegrationTest` covers `project import`,
  the export and the purge of the new tables and the role OWNER. `ProjectsDisabledIntegrationTest` is the flag **off**: no bean, 404, no word of projects on a page, the V63 tables stay empty, `OWNER` cannot be given. The golden files
  `ConsoleClassic*GoldenTest` and the rest of the workspace suite also run with the flag off and hold the Console byte for byte.
- `ConsoleProjectsQueryBudgetTest` holds the list, a listing page and the home page to the budget with the projects on (the number of statements of each is in the log: `[query budget] ...`).
- Browser: `ProjectsBrowserIntegrationTest` (the picker, Projects, People, Brands, the accounts page, for an OWNER and a SELLER, both themes) and `ProjectsBeforeBrowserIntegrationTest` (the "before" pictures), both through
  `scripts/capture-workspace-screens.py` (`"projects"` and `"projectsBefore"` forms); same switches as above (`LG_RUN_WORKSPACE_BROWSER=1`, `LG_CHROMIUM_PATH`, `LG_WORKSPACE_SCREENSHOTS`).

## Performance budget and the component library (ADR-065)

- `api/src/test/java/.../perf/`: `QueryCounter` wraps the data source of the test (`CountingDataSourceConfig`, no library) and counts the SQL statements of a request. `ConsoleClassicQueryBudgetTest`,
  `ConsoleWorkspaceModeQueryBudgetTest` and `ConsoleCachedHomeQueryBudgetTest` hold the home page, the list and a listing page to at most 15 statements (the home page, which sends the 14 statements of the
  eight-week report, is held to the number it sends today unless `console.home-cache-ttl` is on) and to the same number whatever the rows of the page. `WorkspaceSearchIndexIntegrationTest` asks PostgreSQL for the
  plan of the search statement of the list on 100,000 listings and fails on a full scan. They need the database (Docker, or `scripts/test-db-local.sh`).
- `ConsoleComponentTemplateTest` renders every part of the library with its own template engine (no Spring, no database) over `src/test/resources/templates/console-test/component-cases.html`.
  `ConsoleStyleGuideIntegrationTest` renders the style guide in both languages (ids unique, every aria reference exists, no inline style); `ConsoleCssLayersTest` holds the shape of the CSS layers;
  `ConsoleAssetCacheIntegrationTest` and `ConsoleCompressionIntegrationTest` hold the cache and compression headers (the second starts a server on a random port).
- Browser: `ConsoleStyleGuideBrowserIntegrationTest` (with `LG_RUN_WORKSPACE_BROWSER=1`, see above) drives the style guide in Chromium in English and Vietnamese, light and dark; `LG_WORKSPACE_SCREENSHOTS=docs/images/console` keeps
  `components-<language>-<theme>.png`.
- `scripts/compare-console-styles.py` takes 17 pages in both themes (and, with `--styles`, the computed style of every element) from two servers on one database and lists the differences: use it for any change of CSS that
  must not change a pixel. `scripts/seed-perf-data.sh` and `scripts/measure-console-pages.sh` make and measure the 100,000-listing data (local PostgreSQL only).

## Listing page, test of unsaved text and feedback (ADR-068)

- `ListingPageIntegrationTest` (permissions by role of ADR-066, the redirect of `…/edit` with its query, saving, a 409 that keeps what was typed, previous/next by filter and order), `ListingPageEligibilityIntegrationTest` (an Amazon listing
  without a parent is on the page, a parent and a child keep the old pages; the Etsy options and copy), `ListingPageDraftCheckIntegrationTest` (the same findings as the audit, **no row written in any table**, project levels, allowlist and
  watchlist, 65 at most, the limit per person, another client or project), `ListingPageFeedbackIntegrationTest` (a verdict kept, changed, a 404 for another client, project, content or finding, no widget on a test, the rule profile counts it),
  `ListingPageDataIntegrationTest` (export without the note, purge), `ListingPageDisabledIntegrationTest` (flag off: old pages, no route, no bean, no row). They extend `ListingPageBase` (two projects, the people of the matrix) and need the database
  (`scripts/test-db-local.sh`).
- Without a database: `ListingPageSchemaTest` (V65 against the Java lists), `FeedbackTargetWorkspaceTest`, `DraftCheckLimiterTest`, `FindingsPanelTest` (the joining of findings), and the component cases of `ConsoleComponentTemplateTest`.
- `ConsoleListingPageQueryBudgetTest` holds the page to 15 statements (quiet listing, with findings, opened from a list). `ListingPageDraftCheckBenchmarkIntegrationTest` (`LG_RUN_PERF=1`, `LG_PERF_MARKS`) times a test of one listing against a synthetic catalog.
- Browser: `ListingPageBrowserIntegrationTest` (with `LG_RUN_WORKSPACE_BROWSER=1`) drives a seller: edit, test of unsaved text, scroll to a finding, Ctrl+S that keeps the scroll and the field, "false positive", next and previous listing, Vietnamese and a narrow window,
  and reads the database afterwards; `ListingPageBeforeBrowserIntegrationTest` takes the old pages. Both set `LG_WORKSPACE_SCREENSHOTS=docs/images/console` to keep `workspace-listing-*`. Playwright for Python is installed with `pip install playwright pillow`
  (not in the repository); `LG_CHROMIUM_PATH` points at an installed Chromium.
- `ConsoleClassicGoldenBase.sameWeek` replaces the dates of the week and of the reporting period (home page and the link to the report for managers), and the twelve weeks of the chart for managers (the `dd/MM` under each bar, the ISO week of each table row), on both sides before a golden file is compared, so the files do not go stale the next day or the next week (they failed on `main` from 2026-11-29, and again from 2026-11-30 for the chart); every other byte is compared as it was. `ConsoleClassicGoldenDatesTest` (no database) fails when a golden page still holds a day or a week after the replacement.

## Amazon product families (ADR-069)

- `FamilyPageIntegrationTest` (which listings are a family, the orphan, the address of a child, the grid, both languages, who may do what, the columns a person adds), `FamilyListIntegrationTest` (the list by family and by listing, a search that matches a child, the worst state),
  `FamilySaveIntegrationTest` (one save for the whole family, **the database after it**: versions, history rows with the id of the save, the audit of the written listings; nothing written for a listing that did not change or when one row fails; a 409 with every
  colliding cell; the status that follows; history; the person responsible; the clone), `FamilyOperationsIntegrationTest` (the same value, a cell copied, a template of text, each previewed; the test of the changed rows writes nothing; the marks and the summary by rule),
  `FamilyGateIntegrationTest` (the gate of the whole family, a reason that opens it, all or nothing), `FamiliesDisabledIntegrationTest` (flag off: old pages, no route, no bean, no row). They extend `FamilyBase` over `ListingPageBase` (two projects, the people of ADR-066)
  and run on the PostgreSQL of `scripts/test-db-local.sh`.
- Without a database: `FamilyOpsTest` (the three operations), `FamiliesSchemaTest` (V66).
- `ConsoleFamilyQueryBudgetTest` holds the page of a family of 65 children and the list by family to 15 statements.
- Browser: `FamilyBrowserIntegrationTest` (with `LG_RUN_WORKSPACE_BROWSER=1`): the list by family opened, the grid with a marked cell and a template of text. `scripts/capture-workspace-screens.py` takes the pictures.

## Family SKU patterns, added children and export by scope (ADR-070)

- Without a database: `SkuPatternTest` (the tokens, the errors listed at once, the SKU made and read back), `VariationsSchemaTest` (V67), `WorkspaceRoundtripTest` (the `--simulate-no-parent`, `--simulate-changed`, `--simulate-stopped` switches).
- On the local PostgreSQL (`VariationsBase` over `FamilyBase`): `VariationsServiceIntegrationTest` (the counter under parallel requests gives no SKU twice, in the database; a hand-typed and an off-pattern SKU; many children with repeated and empty lines; the state
  "has changes"; stopping a child), `FamilyExportIntegrationTest` (each scope gives exactly its rows; `exported_hash` only for the rows that were exported; with and without the parent row; the operation column; the rows the gate holds back), `VariationsPagesIntegrationTest`
  (the screen of changes: counts, the diff, "no exported version"; permissions; VI/EN), `VariationsCloneIntegrationTest`, `VariationsCustomizeIntegrationTest`, `VariationsDataIntegrationTest`, `VariationsDisabledIntegrationTest` (flag off: no bean, no route, the V67 tables stay empty).
- `ConsoleVariationsQueryBudgetTest` holds the screen of changes to 15 statements, the page of a set to 16 and the export dialog to 17 (the numbers and why are in `docs/deploy-readiness.md`), whatever the number of changed children.
- Browser (`LG_RUN_WORKSPACE_BROWSER=1`): `VariationsBrowserIntegrationTest` (adding children in three steps, the export dialog, the screen of changes with data and empty, light/dark, 390 px; the database is read after the flow) and `VariationsBeforeBrowserIntegrationTest`;
  `scripts/capture-workspace-screens.py` takes the pictures, and with `LG_AXE_PATH` (a copy of axe-core installed for the session, never in the repository) every page of the run is also checked with axe.
- Measuring: `scripts/seed-perf-data.sh --exported`, then `scripts/measure-console-pages.sh` (the rows `workspace-changes` and `workspace-family-export-dialog-65`).

## Máy Windows + Docker Desktop

Everything below was run on 2026-11-30 at `7a5c1e8` on Windows 11 Pro with Docker Desktop 29.9.3 (12 CPUs and 9.7 GiB for Docker), Temurin 21, Git 2.55
(`core.autocrlf=true`), Python 3.14 and Node 26. The shell is **Git Bash**. `<thư mục repo>` is the repository folder; `<thư mục tạm ngoài repo>` is a folder
outside it for logs, pictures, npm packages and settings. Nothing in this section writes a file into the repository except build output (`target/`).

Set these once in every Git Bash window used below:

```bash
cd "<thư mục repo>"
SCRATCH="<thư mục tạm ngoài repo>"        # Git Bash form of the path
APP_PORT=8099
DB_PORT=54329
mkdir -p "$SCRATCH/logs"
```

Docker Desktop must be running. `psql`, `pwsh` and a system-wide Playwright are not needed.

### Build and the full test run

```bash
unset LG_TEST_JDBC_URL LG_TEST_JDBC_USER LG_TEST_JDBC_PASSWORD      # Testcontainers, not a local database
./mvnw -B -fae -Dmaven.test.failure.ignore=true verify > "$SCRATCH/logs/verify.log" 2>&1
grep -E '<<< (FAILURE|ERROR)!|BUILD ' "$SCRATCH/logs/verify.log"
./mvnw -B -pl contract-tools verify
PYTHONUTF8=1 python scripts/check-doc-links.py
git status --porcelain
```

With `maven.test.failure.ignore` every module runs and Maven prints `BUILD SUCCESS` **even when tests fail**: read the `FAILURE` and `ERROR` lines. Before a
commit, the rule of [CLAUDE.md](../CLAUDE.md) is still the plain `./mvnw -B verify`. The full run took 26 minutes, 23 of them in `api`.

**Baseline of 2026-11-30:** 4,193 tests, 5 failures, 4 errors, 20 skipped (the opt-in browser and measurement tests). Three of the errors came from a file left
over in `docs/api/baseline/` on that machine, not from the repository; after it was removed `contract-tools` passed 105 of 105. Every test of
[what still needs Docker](#without-docker-what-still-needs-it) ran and passed with Testcontainers, `ImageChecksDisabledIntegrationTest` included. The other six
failed again when run on their own, in the working copy and in clean exports.

**Since the golden fix of the same day (PR #173)** a full run on this setup has **4 known failures**, the ones of the table below that are not the golden tests:
4,195 tests, 3 failures, 1 error, 20 skipped. Any other failure is new.

| Test | Cause | Where it passes |
| --- | --- | --- |
| `SheetReaderTest.anEntryThatExpandsPastTheEntryLimit…`, `TemplateRequirementsMeasureTest` | **Windows, in main code:** `XlsxReader` creates the temporary file of a workbook above 1 MiB with POSIX permissions, which Windows refuses. The same happens in the running application: such an upload is answered "the file is damaged". | Linux (command below) |
| `ConsoleClassicExplicitGoldenTest`, `ConsoleClassicWorkspaceGoldenTest` (`theMenuAndTheHomeAreThoseOfMain`) | **Any system, fixed in PR #173:** the week labels of the chart (`dd/MM`) and its week rows move every Monday, and `ConsoleClassicGoldenBase.sameWeek` did not replace them. `ConsoleClassicGoldenDatesTest` guards it. | everywhere since #173 |
| `ConsoleCssLayersTest.theBundleIsTheFilesJoined…` | CRLF checkout: the test normalizes the files to LF, the served bundle keeps CRLF. | an LF checkout |
| `PodProfilesTest.shippedVersionsAreImmutable…` | A working copy made before `.gitattributes` asked for LF: `api/src/main/resources/pod/*.json` are still CRLF on disk. | a fresh clone |

The two sheet tests on Linux, from a clean export, with a Maven repository of their own:

```bash
mkdir -p "$SCRATCH/linux/src" "$SCRATCH/linux/m2"
git -c core.autocrlf=false -c core.eol=lf archive HEAD | tar -x -C "$SCRATCH/linux/src"
MSYS_NO_PATHCONV=1 docker run --rm -v "$(cygpath -w "$SCRATCH/linux/src"):/w" -v "$(cygpath -w "$SCRATCH/linux/m2"):/root/.m2" -w /w \
  maven:3.9-eclipse-temurin-21 mvn -B -ntp -pl workspace-sheets -am '-Dtest=SheetReaderTest,TemplateRequirementsMeasureTest' \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

Both `core.autocrlf=false` and `core.eol=lf` are needed for an LF export; the first alone still writes CRLF.

### Browser tests on this setup

```bash
python -m pip install --user playwright pillow
python -m playwright install chromium
npm install --prefix "$SCRATCH/axe" --no-fund --no-audit axe-core

T='ListingPageBrowserIntegrationTest,FamilyBrowserIntegrationTest,VariationsBrowserIntegrationTest,TemplateRequirementsBrowserIntegrationTest'
LG_RUN_WORKSPACE_BROWSER=1 LG_WORKSPACE_SCREENSHOTS="$(cygpath -w "$SCRATCH/screens")" \
  ./mvnw -B -pl api -am "-Dtest=$T" -Dsurefire.failIfNoSpecifiedTests=false test

# the same with axe-core
LG_RUN_WORKSPACE_BROWSER=1 LG_WORKSPACE_SCREENSHOTS="$(cygpath -w "$SCRATCH/screens-axe")" \
  LG_AXE_PATH="$(cygpath -w "$SCRATCH/axe/node_modules/axe-core/axe.min.js")" \
  ./mvnw -B -pl api -am "-Dtest=$T" -Dsurefire.failIfNoSpecifiedTests=false test
```

On 2026-11-30 the four tests passed both times (74 pictures). Only the screens of the variations and of the template requirements call axe; the tests of the
listing page and of the family page do not. A passing run prints nothing about axe in the Maven log; pointing `LG_AXE_PATH` at a missing file makes
`VariationsBrowserIntegrationTest` fail, which shows that the check runs. The tests call `python` on Windows (`LG_WORKSPACE_PYTHON` overrides it).

### Every Console page, per role (ADR-075)

With the application of the next section running with the `dev` profile (its log holds the sign-in links), this walks every page of the workspace Console for each role, takes pictures at 1440, 1024 and 390 px
in both themes, measures sideways scroll and, with `--axe`, runs axe-core. It only reads. The sign-in is limited to 5 links per e-mail in 15 minutes.

```bash
PYTHONUTF8=1 python scripts/audit-console-ui.py --log "$SCRATCH/logs/api.log" --out "$SCRATCH/audit" \
  --role owner=perf-admin@example.test --role seller=perf-owner-3@example.test --axe "$SCRATCH/axe/node_modules/axe-core/axe.min.js"
```

### The application, as a person uses it

`powershell -File scripts/demo-local.ps1` **does not work on this setup** at `7a5c1e8`:

1. Windows PowerShell 5.1 reads the file (UTF-8 without a byte-order mark) as ANSI and stops with parse errors.
2. It stops when the drive of the repository has less than 5 GB free.
3. Its seed step runs `admin demo seed` with the Console on: without `SPRING_MAIL_HOST` the job does not start, and with it the job prints
   `Demo command completed.` and **never exits** (the thread `scheduling-1` stays). Reproduced with the jar and the settings of the `admin` service; the image
   was not built.

Since P-3 both Compose files pass every workspace switch to the `api` container (`WorkspaceComposeFlagsTest`), so `.env.demo` made from `deploy/env.demo-local.example` turns the parts on.

Until that is fixed, run the jar on the host against a database container. The seed script accepts only a database named `lg_test_*` or `lg_perf_*`.

**1. Database and settings**

```bash
docker run -d --name lg-perf-db -p 127.0.0.1:$DB_PORT:5432 \
  -e POSTGRES_USER=listingguard -e POSTGRES_PASSWORD=listingguard -e POSTGRES_DB=lg_perf_local pgvector/pgvector:pg16
until docker exec lg-perf-db pg_isready -h 127.0.0.1 -U listingguard -d lg_perf_local -q; do sleep 1; done

cat > "$SCRATCH/app.env" <<ENV
SERVER_ADDRESS=127.0.0.1
SERVER_PORT=$APP_PORT
SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:$DB_PORT/lg_perf_local
SPRING_DATASOURCE_USERNAME=listingguard
SPRING_DATASOURCE_PASSWORD=listingguard
LISTING_GUARD_CONSOLE_ENABLED=true
LISTING_GUARD_CONSOLE_COOKIE_SECURE=false
LISTING_GUARD_CONSOLE_BASE_URL=http://127.0.0.1:$APP_PORT
LISTING_GUARD_CONSOLE_MODE=workspace
LISTING_GUARD_CONSOLE_DEFAULT_LOCALE=vi
LISTING_GUARD_DEMO_ENABLED=true
LISTING_GUARD_DEMO_CLIENT_NAME=demo
LISTING_GUARD_DEMO_CATALOG_DIR=catalogs/demo
LISTING_GUARD_WORKSPACE_ENABLED=true
LISTING_GUARD_WORKSPACE_AUDIT_ENABLED=true
LISTING_GUARD_WORKSPACE_AUDIT_AUTO_START=true
LISTING_GUARD_WORKSPACE_IMPORT_ROLES=ADMIN,MEMBER
LISTING_GUARD_WORKSPACE_PROJECTS_ENABLED=true
LISTING_GUARD_WORKSPACE_RULE_PROFILES_ENABLED=true
LISTING_GUARD_WORKSPACE_LISTING_PAGE_ENABLED=true
LISTING_GUARD_WORKSPACE_FAMILIES_ENABLED=true
LISTING_GUARD_WORKSPACE_FAMILIES_VARIATIONS_ENABLED=true
LISTING_GUARD_WORKSPACE_TEMPLATE_REQUIREMENTS_ENABLED=true
LISTING_GUARD_MULTIPART_MAX_FILE_SIZE=25MB
LISTING_GUARD_MULTIPART_MAX_REQUEST_SIZE=60MB
ENV
```

`SERVER_ADDRESS` matters: the `dev` profile logs sign-in links and otherwise listens on every network interface. Always open the application as
`http://127.0.0.1`, never as `localhost` (see below).

**2. Build and start** (leave it running; use a second Git Bash window, with the variables above, for the next steps)

```bash
./mvnw -B -pl api -am -DskipTests package
( set -a; . "$SCRATCH/app.env"; set +a
  java -Dstdout.encoding=UTF-8 -jar api/target/listing-guard-api.jar --spring.profiles.active=dev > "$SCRATCH/logs/api.log" 2>&1 )
```

Wait for `curl -sf http://127.0.0.1:$APP_PORT/health`.

For the boards (ADR-074) add `--dashboards` to `--queue`, set `LISTING_GUARD_WORKSPACE_DASHBOARDS_ENABLED=true`, give `perf-admin` the role OWNER, and give each
child the status of its parent before comparing a status number with its list (the seed does not keep that rule of ADR-069). The browser run is
`DashboardBrowserIntegrationTest`.

For the work queue (ADR-073) add `--queue` to the seed command below (two projects, findings, and a cause on 2,000 listings), seed into a **new** database (`--replace` on a seeded one
takes more than ten minutes to delete), and add `LISTING_GUARD_WORKSPACE_QUEUE_ENABLED=true` to the settings. The browser demo of the queue is `QueueBrowserIntegrationTest`.

**3. Data**

```bash
# for measuring: 100,000 listings. For a walkthrough with a working background audit, add: --listings 300 --accounts 3 --checks 500
docker exec -i lg-perf-db bash -s -- --host 127.0.0.1 --port 5432 --database lg_perf_local --exported < scripts/seed-perf-data.sh

# optional: the demo client of admin@example.test (it has checks, but no seller account in the workspace)
( set -a; . "$SCRATCH/app.env"; set +a
  export SPRING_PROFILES_ACTIVE=admin SPRING_MAIL_HOST=localhost          # the mail host only lets the bean start; nothing is sent
  java -Dstdout.encoding=UTF-8 -jar api/target/listing-guard-api.jar demo seed --weeks=6 --seed=42 --admin-email=admin@example.test \
    > "$SCRATCH/logs/demo-seed.log" 2>&1 &
  job=$!
  for i in $(seq 1 300); do grep -qE 'Demo command completed|Application run failed|APPLICATION FAILED' "$SCRATCH/logs/demo-seed.log" && break; sleep 2; done
  grep -E 'Demo command completed|Application run failed|APPLICATION FAILED' "$SCRATCH/logs/demo-seed.log"
  kill $job )                                                             # the job does not end by itself

# without the role OWNER the family and listing pages are read-only for perf-admin
( set -a; . "$SCRATCH/app.env"; set +a; unset LISTING_GUARD_CONSOLE_ENABLED; export SPRING_PROFILES_ACTIVE=admin
  java -Dstdout.encoding=UTF-8 -jar api/target/listing-guard-api.jar account role perf-admin@example.test OWNER )
```

Then **stop the application and start it again** (step 2 without the `package` line): the accounts that were seeded move into the default project only at
start-up.

**4. Sign in** at `http://127.0.0.1:8099/console` with `perf-admin@example.test` (families; `PERF-BIG-P` has 65 children and is the only seeded family with grid
columns) or `admin@example.test`, then take the link from the log:

```bash
grep 'Development sign-in link' "$SCRATCH/logs/api.log" | tail -1
```

A demo account gets 404 on every Console page when `LISTING_GUARD_DEMO_ENABLED` is not `true`; that is intended. `PERF-BIG-P` is full, so "add children"
makes nothing until a child is removed from this throwaway database. To try the `.xlsm` export, upload a workbook below 1 MiB (see the first row of the table
above), import its rows, mark the family ready to export, then export.

**5. Stop and clean up**

Ctrl+C in the window of the application. When it was started in the background, stopping the shell can leave `java` running; stop it by its port:

```bash
powershell -NoProfile -Command "Get-NetTCPConnection -LocalPort $APP_PORT -State Listen -ErrorAction SilentlyContinue | ForEach-Object { Stop-Process -Id \$_.OwningProcess -Confirm:\$false }"
docker rm -fv lg-perf-db                  # removes this container and its anonymous volume only
```

### Measuring the pages

Do steps 1 to 3 above with the 100,000 listings (the demo seed is not needed, the role OWNER is). Before the restart of step 3, stop the background audit from
starting by itself, or it runs while the pages are timed:

```bash
sed -i 's/^LISTING_GUARD_WORKSPACE_AUDIT_AUTO_START=true$/LISTING_GUARD_WORKSPACE_AUDIT_AUTO_START=false/' "$SCRATCH/app.env"
```

Run nothing else heavy, then:

```bash
docker exec lg-perf-db psql -U listingguard -d lg_perf_local -c 'DELETE FROM console_login_rate_limit' -c 'ANALYZE'
scripts/measure-console-pages.sh --url http://127.0.0.1:$APP_PORT --log "$SCRATCH/logs/api.log" --runs 20 --csv "$SCRATCH/logs/pages.csv"
```

Measure twice and report both runs. A sign-in link is limited to 5 per e-mail in 15 minutes, hence the `DELETE` (a table of this throwaway database). The rows
`workspace-listing` and `workspace-listing-from-list` answer 302 when the families are on (an Amazon parent or child redirects to the family page), so the
single-listing page is the `workspace-listing-etsy*` rows; `history` answers 404 in the workspace Console mode. Finish with step 5. The numbers of this
machine are in [deploy-readiness](deploy-readiness.md#windows--docker-desktop-số-đo-ngày-2026-11-30).

### What is particular to Windows

- **`localhost` costs about 200 ms per connection** when the server listens on IPv4 only (`curl` tries `::1` first: 210 ms to connect, 0.5 ms with
  `127.0.0.1`). Measurements through `localhost` are wrong by that much.
- **CRLF.** With `core.autocrlf=true` a file keeps its old line endings until Git rewrites it. `git ls-files --eol <path>` shows `i/lf w/crlf attr/text eol=lf`
  for a stale file; `git cat-file --filters "HEAD:<path>" > "<path>"` rewrites it as a fresh checkout would.
- **Files that cannot be deleted.** Files made by another account (for example a sandbox of a coding agent) can be writable but not deletable; `git pull`
  or `git switch` then prints `unable to unlink old '…': Invalid argument` and stops half way. `icacls "<path>"` shows whether your own account has full
  control. The fix is made once from an administrator PowerShell: `icacls "<repository folder>" /grant "<computer>\<user>:(OI)(CI)F" /T /C`.
- **Python:** use `python`; `python3` is the Microsoft Store shortcut. Set `PYTHONUTF8=1` for scripts that print Vietnamese (the default is cp1252).
- **PowerShell:** Windows PowerShell 5.1 needs a byte-order mark to read a script that has non-ASCII text.
- **Git Bash paths:** `MSYS_NO_PATHCONV=1` for `docker` arguments that are paths inside a container; `cygpath -w` for a path a Windows program reads.
- **No `psql`:** run SQL and `seed-perf-data.sh` inside the database container, as above.
- **Disk:** Docker keeps images, volumes and its build cache in one virtual disk file that grows and does not shrink by itself. Check `docker system df` and
  the free space of that drive before a build of an image.

## Documentation links

`docs/check-doc-links.ps1` (PowerShell) and `python3 scripts/check-doc-links.py` (Linux) check that every relative link, image and `<source>` of `README.md` and `docs/**/*.md` exists.

## Conventions

- A test of a flow with an event after the commit or a background job checks the **final state in the database** (the audit run is
  `DONE`, the rows are there), not only that a method was called.
- No test calls the network.
- Do not run Maven with `-DforkCount=0` (it changes the working directory that `rag-analyzer`'s relative paths rely on).

## Kiểm V3 trên CI

Trong `web/`, `npm ci` và `npm run verify` cài phụ thuộc, kiểm kiểu, lint, chạy Vitest, build và kiểm ngân sách gzip cùng kiểu API.
Chạy `npx playwright install --with-deps chromium` rồi `npm run e2e:v3` để kiểm bảy màn với fixture tổng hợp.
Job **Web V3 (mocked Chromium)** build bundle bằng Vite rồi chạy bộ Playwright này. Khi lỗi, job giữ ảnh và trace tổng hợp trong bảy ngày.

## Mốc giao diện chỉ còn /app

`scripts/ui-journeys/react-baseline.sh <thư mục ra>` (Linux; cần JAR đã build, Java 21, Node từ 22.12 và Chromium cho Playwright) cài PostgreSQL qua
`scripts/test-db-local.sh`, bật `log_statement = all`, nạp fixture tổng hợp rồi chạy `web/e2e/baseline.spec.ts` cho SELLER, LEAD và OWNER trên mọi màn
được liệt kê trong spec. Để dùng PostgreSQL tổng hợp có sẵn trên loopback (ví dụ container), truyền `LG_TEST_JDBC_URL`,
`LG_TEST_JDBC_USER`, `LG_TEST_JDBC_PASSWORD` và `LG_PG_LOG`. Tạo DB riêng tên `lg_test_*` hoặc `lg_perf_*`,
bật `log_statement=all` và cung cấp tệp log SQL đọc được. Dùng thư mục kết quả mới cho mỗi lần chạy.
Dùng DB tổng hợp riêng cho `shell.spec.ts` để mỗi bộ kiểm thử có hạn mức magic link mới.
Script ghi `baseline.json` và `baseline.md`; sao chép hai file vào `docs/ui-baseline/`. Spec thất bại khi có phát hiện axe mức serious hoặc critical,
trang tràn ngang, hoặc request `/app-api` quá 15 câu SQL (ngoại lệ: báo cáo công ty, 25).

## Mốc chất lượng giao diện UX-0 (Console cũ)

Dùng JAR của revision cần đo, Java 21, Python Playwright, Pillow, openpyxl và axe-core.
Fixture dùng dữ liệu tổng hợp và tài khoản `@example.test`. Chạy trên các DB mới.
Lượt chuột và lượt bàn phím có hai bản sao độc lập vì hành trình ghi dữ liệu thật vào fixture.

```bash
scratch=/tmp/lg-scratch/ux0
mkdir -p "$scratch"
./mvnw -B -pl api -am -DskipTests package
python3 -m playwright install chromium  # Hoặc đặt LG_CHROMIUM_PATH tới Chromium sẵn có.
npm install --prefix "$scratch" axe-core@4.11.1
python3 scripts/ui-journeys/workbook.py "$scratch/amazon-synth.xlsm"
```

Lặp bước sau cho cổng 8099 và 8100, mỗi lần trong một shell riêng. Lấy đường dẫn log tương ứng là
`$scratch/mouse.log` và `$scratch/keyboard.log`.

```bash
port=8099
log="$scratch/mouse.log"
eval "$(scripts/test-db-local.sh)"
# Lần đầu, chạy đến khi /health trả UP để Flyway và rulesets sẵn sàng.
LG_UX_AUDIT_AUTO_START=false scripts/ui-journeys/serve.sh "$port" > "$log" 2>&1
# Dừng tiến trình trên. Trong cùng shell, giữ nguyên DB rồi nạp và khởi động lại.
scripts/ui-journeys/seed.sh
scripts/ui-journeys/serve.sh "$port" > "$log" 2>&1
```

Chạy từ đầu repo. Thứ tự vai trò dưới đây mở bằng chứng rủi ro trước khi SELLER sửa bộ,
và đánh giá lượt REVIEWER trên một bộ chờ duyệt riêng. Các bước duyệt bàn giao của SELLER
được ghi riêng trong JSON. Giữ cùng fixture, cờ, phiên bản Chromium và cấu hình máy khi so trước/sau.

```bash
python3 scripts/audit-console-ui.py --journeys \
  --url http://127.0.0.1:8099 --log "$scratch/mouse.log" \
  --keyboard-url http://127.0.0.1:8100 --keyboard-log "$scratch/keyboard.log" \
  --workbook "$scratch/amazon-synth.xlsm" --axe "$scratch/node_modules/axe-core/axe.min.js" \
  --role owner=perf-admin@example.test --role reviewer=perf-owner-2@example.test \
  --role seller=perf-owner-1@example.test --role lead=perf-owner-3@example.test \
  --flag workspace=on --flag projects=on --flag queue=on --flag dashboards=on \
  --flag app.nav=on --flag workbench=on --flag audit.auto-start=on \
  --flag ai-sidecar=off --flag OCR=off --flag embedding=off \
  --out "$scratch/$(date +%F)"
```

`--baseline` ghi MD, JSON và ảnh nén vào `docs/`. Báo cáo HTML và ảnh đủ kích thước ở thư mục
`--out`. Mã thoát 1 cho lỗi chặn hoặc cuộn ngang toàn trang. Ảnh chụp ở bốn chiều rộng, hai chế độ màu.
Axe dùng các tag WCAG 2.0 và 2.1 cấp A/AA. Các nhận diện về nội dung và nút chính là heuristic.
Mỗi phát hiện được gộp theo giao diện, vai trò, màn, mã, chi tiết và vị trí khi có. Ảnh nén ưu tiên các biểu hiện khác nhau để tiện đối chiếu.

- Số trang là số lần điều hướng ở khung chính, gồm lần mở đầu và chuyển trạng thái có đổi địa chỉ.
  JSON giữ thêm các màn được kiểm trong cùng document. Mỗi lần Tab được phát thật, kể cả khi phải
  đi qua các vùng phụ. Báo cáo đánh dấu các hành trình sửa hàng loạt cần hơn 100 Tab. Điền chữ ở chế độ chuột mô phỏng nhập liệu bằng con trỏ. Chọn file dùng
  hộp thoại trình duyệt và đếm lần mở hộp thoại, thao tác với danh sách file của hệ điều hành nằm ngoài số đo.
- Thời gian hành trình gồm chờ ứng dụng và thao tác bàn giao, trừ thời gian chụp và chạy axe.
  Số đo hiệu năng giữ dữ liệu ngay khi tới màn và lấy thêm một mẫu tải lại GET bằng context Chromium mới khi được.
  Kích thước JS/CSS là `encodedBodySize` byte theo dữ liệu Resource Timing. Thời gian tới khi bấm được
  là lúc thấy điều khiển trong viewport nhận hit-test và đang bật. LCP phụ thuộc thời điểm lấy mẫu.
  Fast 3G dùng 150 ms, 1,6 Mbps xuống và 0,75 Mbps lên ở viewport 390 px.
- Dùng `--surfaces console` hoặc `--surfaces app` để chạy riêng từng giao diện với DB mới.
  Khi màn React xuất hiện, `--app-contract <path.json>` nhận `routes` theo các tên `queue`, `board`,
  `review`, `import_page`, `notifications`, `family_prefix` và `bulk_action`, cùng `selectors` ánh xạ locator
  classic sang locator React. Hành trình và bộ đo vẫn đi qua cùng entry point.
  Baseline classic ghi trạng thái `chưa có` khi `/app` trả 401 hoặc 404.

```bash
python3 scripts/audit-console-ui.py --compare docs/ui-baseline/2026-12-04.json "$scratch/new/report.json"
```

Hành trình đăng nhập (UX-7) chạy riêng bằng `--signin`, trên hai bản fixture mới như trên, với một vai `visitor`
không dùng trong bốn hành trình kia (mỗi email chỉ được 5 link trong 15 phút). Bốn kịch bản: đăng nhập từ một trang
đang xem và quay lại đúng trang đó, mở lại link đã dùng, đăng nhập khi tắt JavaScript, đăng nhập lần đầu. Lệnh đọc
link trong log của profile `dev`, đo cả số byte JS của trang đăng nhập.

```bash
python3 scripts/audit-console-ui.py --signin \
  --url http://127.0.0.1:8099 --log "$scratch/mouse.log" \
  --keyboard-url http://127.0.0.1:8100 --keyboard-log "$scratch/keyboard.log" \
  --axe "$scratch/node_modules/axe-core/axe.min.js" --role visitor=perf-owner-7@example.test --widths 1440,390 \
  --flag workspace=on --flag projects=on --flag queue=on --flag auth-mode=MAGIC_LINK --out "$scratch/signin"
```

Chạy tay bản gọn trong cùng môi trường. Lệnh kiểm đúng năm trang, hai chiều rộng và chế độ sáng,
chỉ đo axe và cuộn ngang. Hai lượt thử trên app đã khởi động mất 13,4 và 21,4 giây. Chưa đo phần cài trình duyệt và dựng dữ liệu trên CI.

```bash
python3 scripts/audit-console-ui.py --quick --log "$scratch/mouse.log" \
  --role owner=perf-admin@example.test --axe "$scratch/node_modules/axe-core/axe.min.js" \
  --out "$scratch/quick"
```
