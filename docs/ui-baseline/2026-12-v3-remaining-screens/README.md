# V3 remaining screens: implementation notes

Starting point: `f6b96098119ecad037e4e95b8550250dcb5ca877` (`origin/main`, 18 December 2026).

| Sketch | Implemented alignment | Current contract boundary |
| --- | --- | --- |
| 05 Import file | Clearer wizard progress, account/file/template context at preview, separate invalid and warning rows, responsive review summary. | The server returns aggregate valid/invalid counts and limited issue samples, not a complete per-listing preview or a count of variants. The four existing wizard steps remain because sheet and mapping choices require separate validation. |
| 10 Export file | Export summary, held rows with server reasons and listing links, visible format/version options and confirmation. | Preview is scoped to one seller account. The server does not provide the sketch's combined per-account package overview or ZIP/PDF package manifest. |
| 12 Lead overview | Project workload cards and the server summary table are visible together; report and print remain available. | Seller-specific workload, oldest pending review, and weekly resolution time are not supplied as dedicated overview fields. Existing board tables and charts are shown without invented values. |
| 14 CCO overview | Portfolio project cards and trademark indicators appear first; existing accuracy, template, and trend data remain below. | The server has no prevented-loss, ROI, or pilot-target fields. None are calculated in React. |
| 15 CCO mobile | Two-column project cards at phone width, then trademark, detail tables, and report controls. | The server has no dedicated notification-event headline or seven-day resolution summary. Email deep links still resolve through existing routes. |

The view models and authorization rules remain unchanged. All status, risk, and counts are server supplied. A partial overview retains its coverage warning.

## Visual acceptance, 18 December 2026

[Side-by-side index](index.html) contains before and after Chromium captures for all five screen labels at 1440 and 390 px. Before is the detached original base `f6b96098`; after is `bcdfb0fa`. Both used the same temporary synthetic API fixture, Vietnamese messages, light system theme, fonts, and viewport. The import and export captures show their **initial forms**. They do not demonstrate mapping, preview, held rows, or a completed action. The CCO view uses a synthetic portfolio response in a Lead shell because this temporary fixture did not model an OWNER navigation response; it does not prove OWNER authorization.

Actual image inspection found the import step indicator and back link clearer after the change, and the CCO cards fit into two columns at 390 px. The export initial form shows little visible difference; the held-row styling was not reached by these captures. The portfolio screenshot shows trademark first, followed by project cards. Its synthetic empty tables cannot establish real metric quality. Sketch 15's prominent new-mark notification is absent because the current overview view model has no such event field.

The temporary browser run checked all five labels at 1440 and 390 px in Vietnamese and English and in light and dark system themes: **40/40 combinations passed**, with no serious or critical axe finding and no document overflow. It did not exercise keyboard sequences or long translated values. These checks used mocked API responses and are not a substitute for W1.1's real-backend quality gate.

An isolated PostgreSQL 16/pgvector container and the built Spring Boot JAR started successfully (`/health` returned `UP`). Unauthenticated `/app-api/nav` returned 401, preserving the authorization boundary. The temporary database had no synthetic SELLER, LEAD, or OWNER accounts. The repository's supported UI fixture seed script requires a Linux local `psql` environment, so no authorized import, export, or overview journey could be completed in this Windows session. The isolated container and volume were removed after the attempt. No W1.1 HTTP 500 or History overflow was reached.

## Local evidence

- `npm.cmd ci`: passed, 0 reported vulnerabilities.
- `npm.cmd run verify`: 23 Vitest files and 178 tests passed; typecheck, lint, build, size, token, and API checks passed.
- Existing V3 Playwright layout suite: 14 passed for the previously aligned screens. This does not cover the five screens in this directory.
- Bundle budget: shell plus Listing 111,742 / 120,000 B gzip; import 7,328 B, export 7,217 B, overview 5,784 B against 60,000 B per route.
- Vitest includes axe assertions for import, export, and overview. The temporary browser checks found no serious or critical axe issue on the initial forms and overview screens at 1440 and 390 px in both locales and themes.
- `mvn verify` with the cached Maven 3.10.3 binary and `-Dskip.web=true`: passed, 14,493 Java tests with 0 failures and 0 errors. The repository Windows wrapper did not start under PowerShell, so the cached binary was used.
