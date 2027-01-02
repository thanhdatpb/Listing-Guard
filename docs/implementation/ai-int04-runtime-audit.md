# AI-INT04 audit: runtime and provider compatibility

Audited at `main` `8f6f3daa` (AI-PROVIDER01 merged). Code was read and local tests were used. No request was sent to any provider, and the VPS was not
touched.

## Which code reaches a model

| Path | Used by | Reserves in the ledger | Notes |
| --- | --- | --- | --- |
| `LlmClient` without the managed runtime | context advice, judge, rewrite (the default, `listing-guard.llm.runtime.enabled=false`) | No, `llm_usage` counts only | Failed over on every failure, and ignored purpose routes. |
| `LlmClient` with `LlmRuntime` | the same, and always for a context call | Yes (`llm_attempt`) | One retry at most, only for rate limit, bad status and timeout. |
| `LlmRuntime.policyProvider` | policy analyzer | Yes, with the runtime enabled | One provider, no fallback. |
| `CustomLlmSmoke` | the custom gateway | Yes | Profile `ai-custom-staging & !prod`, eight fixed fixtures. |
| `ApiEmbeddingProvider`, AI sidecar | embeddings, OCR | No | The policy route refused the custom gateway host; these two did not check it. |

The custom gateway cannot be a normal route: `LlmConfig` skips the id `custom`, `LlmRoutePolicy` blocks its host even when someone declares it
free, and `CustomLlmProperties` can only ever reach `BLOCKED_UNVERIFIED`.

## What the external benchmark would meet

The figures below were reported by the owner from runs outside Listing-Guard. They are not reproduced here and prove nothing about the
application, the model behind an identifier, billing or trademark accuracy. The middle column is what the application at `8f6f3daa` does with an
answer of that shape on the strict (custom) path.

| Reported observation | Behaviour at `8f6f3daa` | Changed by AI-INT04 |
| --- | --- | --- |
| 51 of 138 answers reported more completion tokens than asked (498 for a limit of 64; maximum 2471) | Refused, labelled `TRUNCATED` although nothing was cut. The reported counts were dropped: the ledger kept the reservation, with no token counts and no anomaly. | Still refused. Labelled `INVALID_OUTPUT` with anomaly `OUTPUT_OVER_LIMIT`; the counts are recorded and charged to the token budgets. `TRUNCATED` now means a cut answer only. |
| Maximum 2471 completion tokens | Above every limit the application asks for (smoke 256, context 512, judge 600, rewrite 900, policy at most 1500). | Same. |
| Identical input token counts across model families | Accepted when internally consistent. Gateway counts were never used as a price: the cost stays null. | Same. The evaluation report lists input tokens per model so a person can compare them. |
| Each identifier answered | The served `model` field was not checked, and the ledger had no model column. | A served model other than the one asked for is refused (`SERVED_MODEL_MISMATCH`); the ledger records the model asked for (V131). |
| One timeout after 60 seconds | The application gives up after 30 seconds at most: `TIMEOUT`, the reservation stays charged, the route cools for 30 seconds, no retry in staging. | Same. Covered by a test. |
| 79 of 80 synthetic classifications passed | The smoke validated inside the call, so a wrong answer was `INVALID_OUTPUT`. Every other caller validated after the ledger had already written `OK`. | A caller that refuses an answer now marks the attempt `INVALID_OUTPUT` / `SCHEMA_REJECTED`. |
| 139 requests, 241509 tokens | The custom settings cap 30 requests a day and 2 a minute, so the same volume needs five days through the smoke. | The evaluation takes its request and token budget from a written approval, and the smoke limits are unchanged. |

A refusal for an over-limit answer is strict on purpose: with a gateway whose counts cannot be verified, an answer that says it ignored the limit
is not used. If a run shows most answers refused this way, the route is not compatible, and the gateway operator has to answer for the accounting.
The application does not waive the limit.

## Other gaps found

1. Without the managed runtime, a content refusal or an unusable answer was sent on to the next vendor: a second inference that can cost twice
   and goes around a refusal.
2. Without the managed runtime, `listing-guard.llm.runtime.routes.*` had no effect, and `rewrite_repair` did not follow the route of
   `rewrite_suggestion`.
3. The context call's 3 second timeout was fixed in code.
4. The admin overview showed the custom gateway's configuration only: no success, failure, cool-down, budget or anomaly numbers.
5. No repeatable evaluation could run from the packaged application: AI-LIVE01 lives in the test sources.

## Token accounting terms

| Term | Where it lives |
| --- | --- |
| Requested output limit | `llm_attempt.max_output_tokens` |
| Provider-reported completion tokens | `llm_attempt.output_tokens` (null when not reported) |
| Provider-reported reasoning tokens | `llm_attempt.reasoning_tokens` |
| Visible response text | never stored |
| Response actually cut | outcome `TRUNCATED` (`finish_reason` `length`, or the byte limit) |
| Report that cannot be true, or above the limit | `llm_attempt.anomaly` |
| Missing usage | `input_tokens` and `output_tokens` null; the reservation stays charged |
| Verified billing | none. `confirmed_usd` is a vendor's report on routes that declare one, never for the custom gateway |
