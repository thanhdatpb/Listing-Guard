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
  (`Clients`, `HealthReportIndexes`, `ImageCheck`, `PackIdentity`, `PackIdentityContract`, `PersonalizationScreening`, `Plans`,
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

## The fast command (no Docker, no database)

```bash
./mvnw -B -pl core,rule-engine,rag-analyzer,trademark-scanner,variation-checks,personalization-screening,image-checker,workspace-sheets,client,mcp-server,contract-tools,hf-convert verify
```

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

## Documentation links

`docs/check-doc-links.ps1` (PowerShell) and `python3 scripts/check-doc-links.py` (Linux) check that every relative link, image and `<source>` of `README.md` and `docs/**/*.md` exists.

## Conventions

- A test of a flow with an event after the commit or a background job checks the **final state in the database** (the audit run is
  `DONE`, the rows are there), not only that a method was called.
- No test calls the network.
- Do not run Maven with `-DforkCount=0` (it changes the working directory that `rag-analyzer`'s relative paths rely on).
