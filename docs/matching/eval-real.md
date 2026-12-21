# Real catalog evaluation

The supported operator workflow is in [real-catalog-operator-runbook.md](real-catalog-operator-runbook.md).
It packages and runs the existing read-only `RealCatalogEval` tool against one explicitly selected PostgreSQL
catalog version. It is not a synthetic substitute for a real-catalog run.

The evaluator runs the legacy production `TrademarkScanner` and the experimental `Step5Scorer` in parallel,
then measures the evaluation-only H1, H2 and H3 policies. The production default and all thresholds remain
unchanged. Output is aggregate-only and is written outside the checkout.

`RealCatalogEvalTest` uses invented PostgreSQL rows and verifies read-only access, explicit version handling,
the entry bound, repeatable output and the absence of listing/catalog text in the report. That fixture test does
not count as evidence against a real USPTO catalog. The current real-catalog status and the separate internal
pilot process are documented in [scorer-release-decision.md](scorer-release-decision.md) and
[internal-pilot-evaluation.md](internal-pilot-evaluation.md).
