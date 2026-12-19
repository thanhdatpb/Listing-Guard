# Sponsored Products Phase 1 review of PR #300

PR #300 was reviewed against the original request after GitHub reported it already merged at
`ba624c8727fb68fccb7952699a5196bedb92750c`. Fixes belong to a separate draft follow-up; no main push or merge is part of this review.

## Findings and corrections

| Priority | Finding in #300 | Correction and regression coverage |
| --- | --- | --- |
| High | Catching a runtime refusal from the transactional keyword service leaves the outer batch transaction rollback-only. Validation can fail at commit instead of returning FIX findings. | Isolate calls to the existing service in their own transactions; catch expected availability/plan/quota refusals outside that boundary. A database test uses the real proxied disabled service and proves the surrounding batch transaction can commit and a blocked export writes no log. Completed lookups consume their normal quota even if an export later fails. |
| High | The existing keyword service deduplicates normalized phrases, but the adapter assumes one response per input row. Legitimate reuse across ad groups therefore blocks exports. A request larger than its fuzzy budget also guarantees incomplete results. | Reuse `PhraseScreening.prepare` and the active trademark normalizer, screen unique phrases within the configured request/fuzzy budgets, then apply each result to all affected row UUIDs. Tests cover repeated phrases with different case/whitespace across groups and chunking by fuzzy budget. |
| High | Missing Product values, repeated IDs under different names and inconsistent parent IDs are accepted into the downloaded index. | Current-format indexed rows require an explicit SP Product value. Imports reject repeated entity IDs and contradictory parent IDs atomically; validation also rejects inconsistent indexes saved by the older code before they supply Update IDs. |
| Medium | Current Product dropdown validation is skipped. A campaign row can carry an ad group name, and whitespace can hide duplicate keywords. | Check all populated mapped fields, exempt only absent legacy Product/Operation columns, reject campaign/ad-group field mixing, and strip whitespace for duplicate detection without changing exported text. |
| Medium | Writable and informational campaign/group name columns are treated as ambiguous aliases. | Distinguish them in the alias data; read informational names only as fallbacks and keep writes in the writable columns. Synthetic workbooks cover both columns present together. Older persisted maps that point writable fields at informational-only headers are blocked; upload a corrected template and create a replacement batch (with new row UUIDs). |
| Medium | Result imports require Entity and Error Message even when a specific ID and Error Code are sufficient, and legacy results without Record ID use the wrong dialect. Contradictory parent IDs are ignored during name matching. | Accept either error column, infer kind only from unambiguous identity fields when Entity is absent, detect legacy Record Type through alias configuration, and refuse conflicting snapshot IDs. Unmatched/ambiguous rows remain explicit. |
| Medium | An INCOMPLETE stored listing state can pass when the ordinary export gate is disabled. | Ads eligibility admits only current CLEAN/WARNING/NEW_RISK states, still using the existing gate, stored audit and attention services. The adapter regression covers INCOMPLETE and stale results. |
| Low | The configurable campaign cap has an extra hardcoded ceiling, and malformed marketplace configuration keys are accepted. | Remove the arbitrary ceiling (workspace row bounds still apply), validate marketplace keys at configuration time, and cover both with policy regressions. |
| Low | `entity-exists` and `state-required` findings have no message translations. The existing namespace exemption misses them. | Add VI/EN messages and a regression that checks literal ads failure/finding codes against both bundles. |

## Original requirement coverage

| Requirement | Reviewed implementation |
| --- | --- |
| Template upload, alias mapping and account index | Bounded workspace-sheets reads; immutable account header/maps/list versions; downloaded identities/IDs/state only. No uploaded workbook or performance values are retained. |
| Additive `ads_*` model | V93 already merged; typed campaign/group/product-ad/keyword rows, account batches, index, result/error rows and counts-only export log. No existing migration is edited by the review. Tenant data export/erase includes ads. |
| Configurable naming | Data-file default pattern, per-account policy, token generator and bounded pattern validator; mismatch remains WATCH. The company rule is still unconfirmed. |
| Validation | Configured marketplace budget/bid ranges, template lists, keyword duplicates, exact parent names, same-account SKU eligibility using existing gate/audit data, existing keyword lookup with configurable mark severity and neutral wording. No new listing/trademark rules are implemented. |
| Export | Fresh XLSX in uploaded column order; blank Create IDs, indexed Update IDs and bid/budget/state-only changes; configurable campaign cap; revalidation, immutable exported plans and counts-only logs. |
| Result upload | Alias-based XLSX errors matched uniquely by known ID or complete name identity, using the export snapshot. Unknown and ambiguous identities remain unattached. No real result-format acceptance is claimed. |
| Permission | Independent `ads-export`, ADMIN only by default, current session roles and account/project visibility; template and policy management remain ADMIN only. |
| Phase 2 / out of scope | No ads screen, marketplace upload, Ads API, scraping, performance reports, optimization, Sponsored Brands or Sponsored Display. |

## Remaining external verification

A real company template/results file is still needed before enabling production export or starting Phase 2. Confirm legacy operation,
entity/date labels and result aliases. The company must confirm ad types, naming ownership/rule, new-SKU bid source,
brand ownership/keyword policy and allowed export roles. Catalog matches alone do not establish ownership, so matched names remain
visible screening signals rather than legal determinations. The referenced processing-report branch is still absent from origin;
V93 is now applied history and must not be renumbered or edited.

## Verification

The module-scoped verify passed 43 workspace-sheets tests and 74 API tests (ads, spreadsheet safety, upload limits, workspace/schema
conventions, translations, feature-off routing and internal/public API contracts). A final scoped verify passed 16 tests after adding
coverage for every ambiguous alias translation and configurable policy bounds. After the persisted-template compatibility guard, an ads-only verify passed all 35 ads/API tests. The compatibility module passed 105 tests with zero
breaking changes. TypeScript typechecking, generated API consistency, documentation links and whitespace checks passed.

The selected Maven command was:

```sh
./mvnw -B -pl api -am -Dskip.web=true \
  '-Dtest=Ads*Test,Sheet*Test,BodyLimitFilter*Test,WorkspaceRulesTest,ConsoleTextInTemplatesTest,AppApiContractTest#adsRoutesAreAbsentByDefault,AppWebIntegrationTest#internalContractMatchesCommittedSchema,OpenApiIntegrationTest' \
  -Dsurefire.failIfNoSpecifiedTests=false verify
```

The final focused command selected `AdsReviewTest,ConsoleTextInTemplatesTest` with the same module/verify flags. This is a scoped test
report, not a full-repository test claim. The eight unrelated `/app-api/me` CSRF-header snapshot failures previously reproduced on
untouched main in PR #300 were not changed or included in this selected run.
