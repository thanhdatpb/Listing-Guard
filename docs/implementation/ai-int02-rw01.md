# AI-INT02 checkpoint: package D, AI-RW01 evidence-grounded listing remediation

- Task: AI-INT02 (advanced evidence-grounded AI intelligence), package D: evidence-grounded listing remediation.
- Base: `e82af410` (origin/main after packages B and C).
- AI-OPS01: PR #391 merged as `f8573e8d` on 2026-12-30. Merged before this package: A (#392), B (#393), C (#394).
- Branch: `feature/ai-rewrite-fact-guard`. Code commit: `048d5f5a`.
- In this branch: D only. It extends the existing rewrite (ADR-037, ADR-050) and Quick Check preview; no new service.

## Tests run (local, Windows, Testcontainers)

| Check | Result |
| --- | --- |
| `./mvnw -B verify` on the tree of the code commit | 18,204 Java tests, 0 failures, 0 errors, 38 skipped; web 365; API compatibility 0 breaking |
| SQL budget of a previewed fix | at most 15 statements, asserted in `ListingCheckIntegrationTest` |

## Review

An adversarial review before the commit found eight ways past the first version of the fact guard and a stack overflow on a long
token; all are fixed and covered by `RewriteFactsTest`. On 145 hand-written cases the guard now accepts none that should be
refused and refuses 5 that a reviewer would accept (a word moved into "without", a reordered "free from", "two" written "2",
"not all").

## Open and blocked

- The words and negations are bounded English lists: a floor, not proof that a proposal is true. A claim worded outside them passes.
- A preview that passes is not publication approval, and strict publication gates are unchanged.
- No real model was called: rewrite quality is UNVERIFIED (scripted providers only).
- The latency of the extra checks in a preview was not measured, on any host.
- Rollback: revert the code commit. There is no migration and no configuration key.

## Next

Review and merge by the maintainer. `eval/ai/manifest.json` (package E) lists this package's tests under `pending` until then.
