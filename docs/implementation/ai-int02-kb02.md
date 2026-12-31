# AI-INT02 checkpoint: package A, AI-KB02 hybrid retrieval

- Task: AI-INT02 (advanced evidence-grounded AI intelligence), package A: hybrid RAG and semantic search.
- Base: `f8573e8d2c86e5f0f7bcab46b547611c15aaa6cc` (origin/main, the merge of AI-OPS01).
- AI-OPS01: PR #391 merged as `f8573e8d` on 2026-12-30; the main CI run after the merge passed.
- Branch: `feature/ai-knowledge-hybrid-retrieval`. Code commit: `38c15197`.
- In this branch: A only. B (context action plan), C (missed-risk shadow), D (rewrite facts) and E (evaluation index) have
  their own branches.

## Tests run (local, Windows, Testcontainers)

| Check | Result |
| --- | --- |
| `./mvnw -B verify` on the tree of the code commit | 18,169 Java tests, 0 failures, 0 errors, 37 skipped; web 365; API compatibility 0 breaking |

## Evaluation (knowledge/v2, synthetic)

With hashing vectors, as in CI (semantic quality UNVERIFIED): Recall@3 LEXICAL 0.625, SEMANTIC and HYBRID 0.8125; Precision@3
0.435 and 0.565; MRR 1.0, 0.917 and 0.9375; source coverage 0.643 and 0.857; 0 unauthorized retrievals; 23 of 23 citations
valid. One local run with the pinned model is in the [evaluation](../architecture/internal-ip-knowledge-evaluation.md).

## Review

Adversarial reviews before the commit: 13 findings on the first version and 1 on the fixes, all addressed.

## Open and blocked

- Only synthetic fixtures exist: no semantic claim on real knowledge, and the default stays `LEXICAL`.
- `HYBRID` is not better than `SEMANTIC` on v2.
- VPS latency, memory and concurrent load are not measured. Real-data ingestion stays disabled.
- Rollback: keep or set `LEXICAL`; V129 only adds a table.

## Next

Review and merge by the maintainer. The other packages do not depend on this one.
