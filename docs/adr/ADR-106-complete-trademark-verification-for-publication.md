# ADR-106 Complete trademark verification for workspace publication

## Decision

Add the project setting `trademark.verification`. Its default is `LEGACY`. An OWNER or ADMIN with `MANAGE_PROJECT` may select `REQUIRE_COMPLETE_CATALOG` using the existing project settings form. The server resolves the project through the listing's tenant-scoped seller account. The setting row retains the latest editor and update time. Policy changes also write a structured entry to the application audit log.

V103 adds a nullable verification key to the existing listing audit. An audit under strict policy records the key only after the rules and catalog checks complete and applicable design, OCR and Amazon Custom text is checked. The key binds the checked content and template, the Custom payload, the project policy revision and the effective rules, watchlist, profile and catalog generation. A new strict attempt clears older proof before scanning. Historical audit rows keep their existing meaning under `LEGACY` and are missing proof under the strict policy.

An eligible runtime catalog has a non-demo serving snapshot whose database version, activation generation, source metadata and live entries agree with it. The upstream completeness of the source remains an operational requirement. Normalization and the version served continue to be selected by the existing runtime. A complete scan may find zero matches.

`ListingStatusService.Verdict` carries mandatory verification blocks separately from finding levels. All workspace publication callers use the verdict. Strict verification requires the audit infrastructure and the local background executor. An ordinary override may resolve an existing business block after verification is current. It cannot supply missing evidence. Manual removal-only output keeps its distinct authorization and validation path. A recognized family delete under strict policy writes the SKU, delete operation and any fields the template requires for deletion.

Final output is evaluated after acquiring the seller-account lock. It holds the account, project setting and strict listing rows against concurrent edits for the export transaction. Before returning bytes it rechecks strict rows against the latest audit and catalog state. The account lock also serializes review status and approved hash changes. Catalog activation remains independent. The final check reads its authoritative database generation and rejects an in-process snapshot that lags it.

## Rollout and rollback

No project participates until it opts in. Enable strict verification on one pilot project, configure a usable catalog, and request a new audit of existing listings. Publishing remains held until each selected row earns proof. Reverting the policy to `LEGACY` restores the existing eligibility rules and keeps the audit, override and export history.

[Operator procedure](../operations/trademark-readiness/strict-export-rollout.md)
