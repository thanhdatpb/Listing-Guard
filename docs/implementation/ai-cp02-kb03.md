# AI-CP02 and AI-KB03 checkpoint: Copilot answers and knowledge retrieval

- Base: `fa5d0ff7ffcdab040dc3a3bf9f15209c5dbf525b` (origin/main). Branch: `feature/ai-cp02-kb03-copilot-rag`.
- Decisions: [ADR-149](../adr/ADR-149-read-only-listing-copilot.md), section AI-CP02. No new ADR, table or migration.
- AI-DATA02 (catalog quality) runs in parallel. Nothing here touches trademark scoring, thresholds, ingestion or its datasets.

## Inventory before the change

| Area | State at the base | Now |
| --- | --- | --- |
| Fixed questions, server-written answers, rights read again on every request and after a model | IMPLEMENTED | Unchanged |
| Eligibility before ranking, content hash and model identity, lexical fallback, conflict and abstention, citation check | IMPLEMENTED | Unchanged |
| Tenant-scoped model cache, budgets and routes (AI-OPS01), recheck of a rewrite, flags off | IMPLEMENTED | Unchanged |
| What an answer says was found | PARTIAL: lines of text | Findings with place, words, mark and kind of match |
| Trademark summary and next actions | PARTIAL: no grouping by mark, no catalog state, no split by who acts | Done |
| Source of a policy answer | PARTIAL: database id of a document | Key, revision, domain, outcome of a case |
| Rewrite preview | PARTIAL: proposal only | Before and after, reasons, findings left open |
| Topic terms of lexical retrieval | PARTIAL: English base forms only | Prefixes and Vietnamese phrases, length-normalized |
| Copies of one text in a result | PARTIAL: each took a place | Cited once, the others named |
| Vector indexing | PARTIAL: one call, all or nothing | Batches of 64, resumable, missing ones counted |
| Versioned retrieval set, Copilot rubric, kinds of evidence on the page | MISSING | knowledge/v3, [rubric](../architecture/copilot-readiness.md), labelled |
| Live model, blind set labelled by a person, VPS figures, real knowledge | BLOCKED | BLOCKED |

## What is reused

`PolicyKnowledgeStore` (eligibility, ranking, conflicts, citation check), `knowledge_chunk_vector` and the AI sidecar, `ContextIntelligence` through
`ListingExplanation`, `ListingRewriter` and its evaluator, `LlmClient` routes and quota, the page of a listing and its permission checks. No second vector store,
RAG framework or pipeline.

## Action contracts

The request and its five questions are unchanged. The additions to the answer are in `web/src/api/app-api.json`:

| Question | Adds | Model |
| --- | --- | --- |
| `WHY_REVIEW` | structured findings, approved knowledge for at most two topics, what was not checked | `listing-context`, not for one clear exact match |
| `TRADEMARK_SUMMARY` | one group per mark, the catalog that was served, a note when it changed or was partial | none |
| `NEXT_ACTIONS` | what the seller can edit apart from what needs a reviewer | none |
| `POLICY_QUESTION` | key, revision and domain of each source | none |
| `REWRITE_PREVIEW` | text before, reason of each change, findings still open | the rewrite, when it is on |

## Retrieval

Scope (tenant, project, marketplace), topic, product, brand, approval, authority and dates filter the documents in SQL; the ranking only ever reads those, at most
40. `LEXICAL` (default) ranks with the server's `to_tsquery` of the topic; `SEMANTIC` and `HYBRID` use the pinned local model when every candidate chunk has a
current vector, else `LEXICAL`. A contradiction between case outcomes is `CONFLICT` and both sides are returned. Too many candidates or a failed citation check
abstains; a database error is `UNAVAILABLE`. The custom gateway is not an embedding provider.

## Citations and evidence

Every reference id is written by the server: the stored check (F), the catalog that check used (C), marketplace policy pages (P), reviewed knowledge (K). No model
writes a sentence, a link or an id. Knowledge is cited by key, revision and domain, never by title or text, and only after the store checked it again.

## Behaviour without a provider

Every question but the preview is answered from stored data. No model: the server's explanation (`ai: FALLBACK` with the reason). No sidecar: lexical ranking.
Knowledge reading off: the policy answer says so. A failed knowledge read leaves the check and the listing untouched.

## Flags

| Flag | Default |
| --- | --- |
| `listing-guard.workspace.copilot.enabled` | `false` |
| `listing-guard.llm.context.knowledge-reading-enabled` | `false` |
| `listing-guard.llm.context.tenants` | empty |
| `listing-guard.llm.rewrite.enabled` | `false` |
| `listing-guard.policies.knowledge.retrieval` | `LEXICAL` |

## Evaluation

[knowledge/v3 before and after](../architecture/internal-ip-knowledge-evaluation.md): with the pinned model, Recall@3 `LEXICAL` 0.594 to 0.938, `SEMANTIC`
0.875 to 0.906, `HYBRID` 0.844 to 0.969; v2 unchanged. The set was used to choose the terms, so it is a development set, not a holdout. Hashing vectors, as in CI,
say nothing about meaning. Usefulness of the answers to a person: NOT_MEASURED.

## Resources (4 vCPU, 7.8 GiB host)

A `WHY_REVIEW` answer adds at most two knowledge reads (statement limit 600 ms each). Each request stays within 15 statements; the rewrite preview uses all 15.
`LEXICAL` needs no sidecar and no extra memory. The other modes add one question embedding per topic and process (1 s limit, then lexical for 5 s). Indexing is
at most 2,000 chunks a run. Nothing was measured on the VPS and nothing was run against it.

## Rollback

Set `listing-guard.workspace.copilot.enabled` to `false`, or revert the branch: there is no migration and no stored data changes shape.

## Before activation

The conditions of ADR-149 (measured live run, held-out set labelled by a person, resource figures of the target host, approval of the data sent and its
retention, checks of injection, guessed ids and revoked membership), and for reviewed knowledge those of
[AI-KB01](../architecture/internal-ip-knowledge-base.md).

## Known limits

- The Copilot gives retrieval no product, so knowledge filed for one product is not applied.
- `WHY_REVIEW` reads knowledge for the first two topics only.
- The stored check holds no owner, live status or goods and services; the answer says so.
- A finding sentence stays in the language of its ruleset (Vietnamese), as on the listing page.
- A change in a rewrite is explained only when the preview's own check reported the finding before it.

## Tests run

Local, Windows, 2027-01-02. No live model call; synthetic data only.

| Check | Result |
| --- | --- |
| `mvnw -B verify -Dtm.risk02=true` | success: 18,338 tests, 0 failures, 38 skipped (API 3,040, 35 skipped) |
| `python scripts/ai-eval.py --reports-only`, `scripts/test_ai_eval.py` | no present test failed or left out (10 PARTIAL, 3 BLOCKED, 1 NO-GO) |
| `npm run verify` in `web/` | 373 tests |
| `npm run e2e:v3` | 157 passed; in two earlier runs one test of the listing preview, a screen not touched here, failed (`etsy at 1280, vi`), and alone it passed 8 of 8 |
| `docker compose config --quiet`: development, production and its two overrides, the `ai` profile, AI staging | valid with made-up values |
| `python scripts/check-doc-links.py` | no missing links |
| API compatibility against `v0.10.0` | no breaking change; `/api/v1` is not changed |
