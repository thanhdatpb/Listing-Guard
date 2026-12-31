# AI-INT02 checkpoint: package C, AI-RISK02 missed-risk shadow research

- Task: AI-INT02 (advanced evidence-grounded AI intelligence), package C: missed-risk discovery, shadow research only.
- Base: `7f1d99673c19ed8a40cf7dc385413e63cf24dda4` (origin/main).
- AI-OPS01: PR #391 merged as `f8573e8d` on 2026-12-30; the main CI run after the merge passed. Package A (AI-KB02): PR #392
  merged as `c46f4728`.
- Branch: `feature/ai-missed-risk-shadow`. Code commit: `b94e3247`.
- In this branch: C only. B (context action plan, PR #393), D (rewrite facts) and E (evaluation index) have their own branches.

## Tests run (local, Windows, Testcontainers)

| Check | Result |
| --- | --- |
| `./mvnw -B verify` on the tree of the code commit | 18,170 Java tests, 0 failures, 0 errors, 38 skipped (the study is one of them); web 365; API compatibility 0 breaking |
| The study with the command in its report (`-Dtm.risk02=true`) | Passed; its `target/missed-risk-shadow.json` matches the figures of the report |

## Evaluation

[AI-RISK02 report](../quality/trademark/missed-risk-shadow.md): **NO-GO** for enabling any of the five signals. Under ruleset
12n they ask 16 questions and name the labelled mark on 9 of 155 missed "fix now" records; under 12m (noise reduction) they
add none of the 69 it still misses. Most misses are marks no register holds.

## Open and blocked

- The sets are public and synthetic: no production accuracy and no blind proof.
- No candidate is checked against a verified catalog, and no model proposes hypotheses: no model call is authorized.
- 12m was measured with the committed word list, not the server's.
- Rollback: nothing to roll back. The branch adds a test that runs on request and documents; no product file changes.

## Next

Review by the maintainer. Do not enable a signal from this study.
