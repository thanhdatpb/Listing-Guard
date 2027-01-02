# ADR-148 — One answer is bought once, and a model is measured only in staging

Proposed, 2027-01-02 (AI-INT04). Amends ADR-036 item 3 (failover) and ADR-146 (which routes may be called).

## Why

The custom gateway was measured outside the application. Its answers reported more output tokens than the request allowed (up to 2,471),
the same input counts for different model families, and one call timed out. An audit of the application against those results
([ai-int04-runtime-audit.md](../implementation/ai-int04-runtime-audit.md)) found:

- without the managed runtime a cut, refused or unusable answer was asked again at the next provider;
- `listing-guard.llm.runtime.routes.*` had no effect without the managed runtime, and `rewrite_repair` did not follow the rewrite's route;
- the listing context had a fixed time limit of 3 seconds;
- the embedding backend and the AI sidecar did not refuse the custom gateway, as the model routes do;
- there was no repeatable way to measure a model through the application.

## Decision

1. **No second inference after a cut, refused or unusable answer.** Only a timeout, HTTP 429 or another failed HTTP exchange (an error
   status, or a body with no answer in it) moves to the next route, with and without the managed runtime. This changes ADR-036 item 3.
   Asking again costs again, and asking another model after a refusal goes around the refusal.
2. **Usage reports decide nothing that they cannot prove.** `TRUNCATED` means the provider says it cut the answer. An answer that reports
   more output tokens than asked is not used (`INVALID_OUTPUT`, anomaly `OUTPUT_OVER_LIMIT`): the limit is not waived. The custom
   gateway's answer is also refused when its totals do not add up (`INCONSISTENT_USAGE`) or it names another model
   (`SERVED_MODEL_MISMATCH`). A refused answer keeps its reported counts in the ledger (`llm_attempt.model`, `anomaly`, migration V131)
   and does not give its reservation back. A reported count is never billing.
3. **Routes by purpose hold on both paths.** Purposes: `listing-context`, `design-context` (the risk explanation),
   `trademark_context_judge`, `rewrite_suggestion`, `rewrite_repair` (follows the rewrite's route unless it has its own),
   `policy-analysis` (its one provider is `policy-analyzer`) and `custom-synthetic` (staging evaluation). No ranking of models is built in.
4. **The custom gateway is synthetic staging only.** No model route, embedding backend or sidecar address may be its host; the
   application does not start with such an embedding or sidecar address.
5. **The listing context's call limit is configurable**, `LISTING_GUARD_LLM_CONTEXT_TIMEOUT`, 500 ms to 7 s, 3 s by default. The whole
   advisory step still gives up after 8 s.
6. **A staging evaluation** runs committed synthetic cases one at a time and once each, through the managed runtime, only with a dated
   written approval and only against a database that holds nobody's work ([provider evaluation](../ai/provider-evaluation.md)). Its report
   changes no route.
7. **The admin overview** shows the configured routes, and for the viewer's company the answered, failed, timed-out, fallback and
   anomalous attempts of the last 7 days with their median time, and today's budget. No key, address, prompt or answer is shown.

Not done: no automatic routing by benchmark result; no retry; no shadow traffic; no model for keyword screening, which stays
deterministic.

## Consequences

- An installation without the managed runtime no longer gets a second opinion when the first provider cuts the answer, refuses, or
  reports more tokens than asked. The LLM step is then skipped and the deterministic result stands, as for a provider outage.
- An installation that pointed embeddings or the sidecar at the custom gateway stops at start-up.
- The admin overview's figures cover only the calls the managed runtime reserved; with it off, most features are not in the ledger.

## Rollback

Revert the change. Migration V131 only adds two nullable columns, which an earlier version ignores. No stored result depends on this ADR.
