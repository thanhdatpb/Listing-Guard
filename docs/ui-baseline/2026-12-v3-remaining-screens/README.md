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

Screenshots and browser accessibility results need a synthetic-data backend run. The existing Linux-only `scripts/ui-journeys/react-baseline.sh` covers the earlier screens; W1 owns the shared browser gate and fixture infrastructure.

## Local evidence

- `npm.cmd ci`: passed, 0 reported vulnerabilities.
- `npm.cmd run verify`: 23 Vitest files and 178 tests passed; typecheck, lint, build, size, token, and API checks passed.
- Existing V3 Playwright layout suite: 14 passed for the previously aligned screens. This does not cover the five screens in this directory.
- Bundle budget: shell plus Listing 111,742 / 120,000 B gzip; import 7,328 B, export 7,217 B, overview 5,784 B against 60,000 B per route.
- Vitest includes axe assertions for import, export, and overview. Browser axe at 1440 and 390 px for these five screens remains unverified.
- `mvn verify` with the cached Maven 3.10.3 binary and `-Dskip.web=true`: passed, 14,493 Java tests with 0 failures and 0 errors. The repository Windows wrapper did not start under PowerShell, so the cached binary was used.
