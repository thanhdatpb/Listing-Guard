# AI-INT02 checkpoint: package E, AI-EVAL02 unified evaluation

- Task: AI-INT02 (advanced evidence-grounded AI intelligence), package E: one index of the AI evaluations.
- Base: `1cb7775b` (origin/main with packages A to D).
- AI-OPS01: PR #391 merged as `f8573e8d` on 2026-12-30.
- Packages merged before this one: A AI-KB02 (#392, `c46f4728`), B AI-CTX02 (#393, `218f7b77`), C AI-RISK02 (#394, `e82af410`),
  D AI-RW01 (#395, `1cb7775b`).
- Branch: `feature/ai-evaluation-unified`. Code commits: `595e2ef5`, `88535cea`.
- In this branch: `eval/ai/manifest.json`, `scripts/ai-eval.py` with its tests, `AiEvaluationManifestTest` and a few added
  assertions in existing tests. No product code, migration, configuration key or `/api/v1` change.

## Tests run (local, Windows, Testcontainers)

| Check | Result |
| --- | --- |
| `./mvnw -B verify -Dtm.risk02=true` on the tree of `88535cea` | 18,208 Java tests, 0 failures, 0 errors, 37 skipped; web 365; API compatibility 0 breaking |
| `python scripts/ai-eval.py --reports-only` on those reports | no listed test failed or was left out; 9 entries PARTIAL |
| `python scripts/test_ai_eval.py` | 3 tests passed |

PARTIAL means every listed test passed and something of the entry is blocked. All 7 tracks are PARTIAL. Of the 8 gates, 6 pass;
`no-ai-strict-override` and `no-automatic-change` are PARTIAL. All 20 scenarios pass.

## Open and blocked

- No real or paid model was called. The quality of a live model (action plan, trademark judge, rewrite) is UNVERIFIED: it needs a
  provider key, data approval and a reviewer.
- Accuracy on real listings and a blind holdout: no authorized production data. All fixtures are synthetic.
- No test runs a scripted model inside a strict publication path, so that a model answer cannot open the gate is not proven end
  to end.
- Unauthorized writes are tried for the trademark reviewer role and for paused or removed membership only.
- Latency and resources were measured only locally; nothing was measured on the target host, and peak memory was not measured.

## Decision

- GO to merge this package: tests, scripts, evaluation data and documents only.
- NO-GO to enable the AI features in production until latency, memory and I/O are measured on the target host and model quality is
  checked on reviewed data. NO-GO for the candidate signals of AI-RISK02.

## Rollback and next

Rollback: revert the two code commits. Next: review and merge by the maintainer, then the open items above.
