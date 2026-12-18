# Web V3 quality gate — 2026-12-18

Base `f6b96098119ecad037e4e95b8550250dcb5ca877` matched `origin/main` and [main CI 50228563138](https://github.com/thanhdatpb/Listing-Guard/actions/runs/50228563138).
Branch `test/web-v3-quality-gate`. The Spring JAR was built from the base commit. Browser coverage commit `475295a3d9c5dba2e4e95b8550250dcb5ca877`. Real-baseline harness commit `2eb846a421f97c087981f4d565260079d00f61c6`.

## Browser coverage

| Suite | Existing coverage at the base | W1 scope |
| --- | --- | --- |
| `npm run e2e:v3` | Mocked `/app-api` through Vite preview. Seven screens, Vietnamese, 1440 and 390 px. Axe used both system themes. Overflow and the optional screenshots used light mode. | Same seven screens in Vietnamese and English. Each locale and viewport checks light and dark for actual theme, document width, row wrapping and serious/critical axe findings. |
| `shell.spec.ts` | Real Spring and PostgreSQL. Role landing/menu and LCP, system theme, project switch, missing route and recovery of a session. | Existing smoke tests preserved. |
| `baseline.spec.ts` | Real Spring and PostgreSQL. 25 requested static routes × three roles × two sizes × two themes, with a separate timing and SQL pass. | Records final paths and rendered headings. Adds role landing and menu assertions, project picker checks, scoped listing results, and denial of out-of-scope reads. |
| `scripts/ui-journeys/` Python journeys | Real Spring journeys, sign-in, quality/performance and synthetic workbook operations. | Existing tooling remains available for broader workflows. |

Mocked route coverage includes Listing, listing content and images, Trademark, keyword results, Review, and the accounts section of project settings. The fixtures keep sample listing content and some server-provided preview copy in Vietnamese during the English run. English assertions cover the translated application messages, navigation and state labels where exercised.

The state tests cover a deferred Listing read followed by HTTP 500 and keyboard retry, an empty attention tab, HTTP 403 from navigation, and explicit `PARTIAL` and `NONE` listing risk values. They assert those values never render the `OK` label and exercise the skip link and the named search dialog with a keyboard. The tests use synthetic responses and block cross-origin browser requests.

## Commands and environment

The local environment ran Debian 13 x86-64, Node 24.22.3, npm 11.19.1, Playwright 1.65.2 and Chromium Headless Shell 159.0.8154.6. The real run used Temurin JDK 21.0.13.1, Spring Boot 4.2.0 and PostgreSQL 16.16 with pgvector in Docker 29.9.2. The database and app were reachable on loopback only.

```sh
git fetch origin main
git rev-parse origin/main
cd web
npm ci
npm run verify
npx playwright install chromium
LG_V3_PORT=4199 LG_V3_SHOTS_DIR=/workspace/work/w1-v3-stable-shots npm run e2e:v3
cd ..
./mvnw -B -Pweb-system-node -pl api -am -DskipTests package
./mvnw -B verify
git diff --check
```

On Cloud, npm and Playwright caches used `npm_config_cache=/workspace/work/npm-cache` and `PLAYWRIGHT_BROWSERS_PATH=/workspace/work/pw-browsers`. Maven used `JAVA_HOME=/workspace/work/jdk21`, `MAVEN_USER_HOME=/workspace/work/m2`, `MAVEN_OPTS='-Dmaven.repo.local=/workspace/work/m2/repository -Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts'` and `-s /workspace/work/w1-maven-settings.xml` for the workspace HTTPS proxy.

The bundled native PostgreSQL helper could not install its packages in Cloud. `bash scripts/ui-journeys/react-baseline.sh /workspace/work/w1-native` reached `scripts/test-db-local.sh: line 53: sudo: command not found`. The retry used the repository's `pgvector/pgvector:pg16` image, digest `sha256:e6d8e5e37ceb25639628e11ca011b90ff6f2b7beb9c2698b2575f3b0038a4c30`, and a fresh synthetic database.

```sh
export LG_TEST_JDBC_URL=jdbc:postgresql://127.0.0.1:54329/lg_test_w1
export LG_TEST_JDBC_USER=listingguard LG_TEST_JDBC_PASSWORD=listingguard
docker run -d --name lg-w1-baseline-db -p 127.0.0.1:54329:54329 \
  -e POSTGRES_USER="$LG_TEST_JDBC_USER" -e POSTGRES_PASSWORD="$LG_TEST_JDBC_PASSWORD" \
  -e POSTGRES_DB=lg_test_w1 pgvector/pgvector:pg16 -p 54329 -c log_statement=all
mkdir -p /workspace/work/w1-real
export LG_PG_LOG=/workspace/work/w1-real/postgres.log
docker logs -f lg-w1-baseline-db > "$LG_PG_LOG" 2>&1 &
PATH="/workspace/work/w1-bin:/workspace/work/jdk21/bin:$PATH" \
  scripts/ui-journeys/react-baseline.sh /workspace/work/w1-real
```

The `psql` adapter in `/workspace/work/w1-bin` invoked `docker exec -i -e PGPASSWORD lg-w1-baseline-db psql "$@"` because the host had no PostgreSQL client. The runner used the built JAR and the existing synthetic seed. It enabled phrase screening for the synthetic run. CI installs browsers with `npx playwright install --with-deps chromium` and uploads screenshots and traces from the mocked suite on failure.

The measured repeat provisioned a fresh database with `docker exec lg-w1-baseline-db createdb -p 54329 -U listingguard lg_test_w1_final`. It used the same command above with `LG_TEST_JDBC_URL=jdbc:postgresql://127.0.0.1:54329/lg_test_w1_final` and `LG_PG_LOG=/workspace/work/w1-real-final/postgres.log`, and called `scripts/ui-journeys/react-baseline.sh /workspace/work/w1-real-final`. The shell suite ran on a separate fresh `lg_test_w1_smoke` database at `http://127.0.0.1:8100` with `npm run e2e -- shell.spec.ts --reporter=line` and passed all six tests. An earlier smoke run reused the first baseline fixture and received no new development sign-in link in its final test.

## Mocked results

`npm ci` installed 279 packages. `npm run e2e:v3` passed **36 tests** in 2.6 minutes on an isolated copy of the built bundle. This covered 56 screen/locale/viewport/theme combinations and 12 additional state or search audits. There were **zero serious or critical axe findings, zero document-level horizontal overflows and zero wrapping-row failures**. The gate applies to synthetic data, Chromium and the viewports above. The 390 px English Listing captures matched the original PNGs byte for byte on a separate run in both themes.

`npm run verify` passed 177 Vitest tests in 23 files along with typecheck, lint, build, route-size, token and generated API checks. Shell plus Listing measured 111,705 / 120,000 B JS gzip and 6,607 / 25,000 B CSS gzip. The measured listing edit chunk was 133,380 / 200,000 B gzip.

Representative screenshots from the same run:

- [Listing, 1440, Vietnamese light](2026-12-18-web-v3/04-listing-1440-vi-light.png)
- [Listing, 390, English dark](2026-12-18-web-v3/04-listing-390-en-dark.png)
- [Review, 1440, English light](2026-12-18-web-v3/11-lead-duyet-1440-en-light.png)
- [Review, 390, Vietnamese dark](2026-12-18-web-v3/11-lead-duyet-390-vi-dark.png)

## Real-backend results

The runner opened 25 requested paths per role at 1440 × 900 and 390 × 844 in light and dark.
Each visit recorded the final pathname and rendered heading. A missing-page heading denotes the role-specific shell response observed in that run.
The timing sample includes those shell responses and measures navigation to visible main content plus network idle. It reflects the local synthetic seed on a shared machine.

| Role | Browser visits | Requested paths with a screen heading | Requested paths with the missing-page heading |
| --- | ---: | ---: | ---: |
| SELLER | 100 | 11 | 14 |
| LEAD | 100 | 6 | 19 |
| OWNER | 100 | 4 | 21 |

### Routes with a screen heading

- SELLER — `/app/listings`, `/app/export`, `/app/export/sets`, `/app/export/changes`, `/app/export/posted`, `/app/review`, `/app/trademark`, `/app/check`, `/app/check/keywords`, `/app/check/history`, `/app/check/reaudit`.
- LEAD — `/app/listings`, `/app/review`, `/app/overview`, `/app/overview/report`, `/app/trademark`, `/app/projects/members`.
- OWNER — `/app/review`, `/app/overview`, `/app/overview/report`, `/app/trademark`.

Listing detail and assets require fixture IDs and were covered by the mocked suite. The real baseline visits the fixed paths above and checks the landing menu and project selector separately.

| Measure | Observed |
| --- | ---: |
| Serious or critical axe findings by visit | 0 |
| Visits with document-level overflow | 2 |
| Navigation samples | 120 |
| Navigation p50 / p95 (ms) | 1024 / 1413 |
| SQL request replays | 25 |
| Peak SQL statements on the company report | 23 |
| Peak SQL statements on other requests | 15 |

### Project access

| Role | Landing route | Project codes exposed by the picker | Out-of-scope listings read |
| --- | --- | --- | --- |
| OWNER | `/app/overview` | `PERFA`, `PERFB`, `PERFD`, `PERFG` | Company-wide access in fixture |
| SELLER | `/app/listings` | `PERFA`, `PERFB` | `PERFG` → HTTP 404 |
| LEAD | `/app/review` | `PERFB` | `PERFA` → HTTP 404 |

SELLER and LEAD each selected Perf Beta and received listings exclusively under `Perf Account 02 · Synthetic Brand 2`. The role-navigation and project-isolation test passed.

### Findings

- SELLER `/app/check/history` at 390 px, light mode, had a document width of 594 px.
- SELLER `/app/check/history` at 390 px, dark mode, had a document width of 594 px.
- LEAD GET `/app-api/overview/report/verdicts` returned HTTP 500 after 15 SQL statements. Spring reported `NoSuchMessageException: No message found under code 'phrase.verdict.BLOCK' for locale 'vi'.`
- OWNER GET `/app-api/overview/report/verdicts` returned HTTP 500 after 14 SQL statements. Spring reported `NoSuchMessageException: No message found under code 'phrase.verdict.BLOCK' for locale 'vi'.`
- All observed SQL replays stayed within their existing statement budgets, including the company-report allowance of 25.

The baseline returned a failing exit status on the real-backend findings. The harness retains each role’s measurements across worker failures.

[Measured route, timing, axe, overflow, access and SQL records](2026-12-18-web-v3/real-baseline.json).

### Maven verification

The default local `./mvnw -B verify` stopped in `TemplateRequirementsMeasureTest.aTemplateOfAboutFiveMegabytesIsReadInUnderThreeSeconds`. The best read was 5,450 ms with a 3,000 ms local limit. Focused retries measured 9,764 ms and 5,353 ms, the latter with a workspace-writable Fontconfig cache. The hosted CI budget was already 6,000 ms. A separate `CI=true FONTCONFIG_FILE=/workspace/work/w1-fonts.conf ./mvnw -B verify` run passed this workbook gate at 5,035 ms. See the draft pull request checks for the hosted result.

### Recommendation

**NO-GO for the next UI branch.** Resolve the real-backend verdicts error and mobile History overflow, then rerun the real baseline. Review project Settings routing for the LEAD fixture when using the account-section mock as evidence.

### Missing-page route triage

The fixed-path baseline uses a role-specific missing-page shell for access denials. All paths below are implemented, but the listed roles cannot open them in this synthetic fixture. None is linked from that role's main menu: the LEAD Settings link targets `/app/projects/members`, which rendered successfully. The mocked accounts screen does not establish access to `/app/projects/accounts` for this fixture. No authorization rule or route changes are needed.

| Path | Role(s) seeing missing page | Classification |
| --- | --- | --- |
| `/app/listings` | OWNER | Intended: role not allowed |
| `/app/import` | SELLER, LEAD, OWNER | Intended: role not allowed |
| `/app/export` | LEAD, OWNER | Intended: role not allowed |
| `/app/export/sets` | LEAD, OWNER | Intended: role not allowed |
| `/app/export/changes` | LEAD, OWNER | Intended: role not allowed |
| `/app/export/posted` | LEAD, OWNER | Intended: role not allowed |
| `/app/overview` | SELLER | Intended: role not allowed |
| `/app/overview/report` | SELLER | Intended: role not allowed |
| `/app/check` | LEAD, OWNER | Intended: role not allowed |
| `/app/check/keywords` | LEAD, OWNER | Intended: role not allowed |
| `/app/check/history` | LEAD, OWNER | Intended: role not allowed |
| `/app/check/reaudit` | LEAD, OWNER | Intended: role not allowed |
| `/app/projects` | SELLER, LEAD, OWNER | Intended: role not allowed |
| `/app/projects/members` | SELLER, OWNER | Intended: role not allowed |
| `/app/projects/brands` | SELLER, LEAD, OWNER | Intended: role not allowed |
| `/app/projects/nice-classes` | SELLER, LEAD, OWNER | Intended: role not allowed |
| `/app/projects/sku-patterns` | SELLER, LEAD, OWNER | Intended: role not allowed |
| `/app/projects/rules` | SELLER, LEAD, OWNER | Intended: role not allowed |
| `/app/projects/accounts` | SELLER, LEAD, OWNER | Intended: role not allowed |
| `/app/projects/requirements` | SELLER, LEAD, OWNER | Intended: role not allowed |
| `/app/projects/audit` | SELLER, LEAD, OWNER | Intended: role not allowed |
| `/app/projects/watchlist` | SELLER, LEAD, OWNER | Intended: role not allowed |
| `/app/projects/keys` | SELLER, LEAD, OWNER | Intended: role not allowed |

### Follow-up verification on Windows

The focused Spring tests now pass for both LEAD and OWNER verdict requests with synthetic data. The mocked V3 suite covers History at 390 px in Vietnamese and English, light and dark. Docker is available through Testcontainers, but this Windows host has no Linux `psql` executable; no client was installed. The full `scripts/ui-journeys/react-baseline.sh` run, real Spring browser route and overflow matrix, real `shell.spec.ts`, and SQL/timing replay remain to be rerun in a Linux environment with `psql`.
