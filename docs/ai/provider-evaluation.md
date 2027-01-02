# Custom provider evaluation

## Initial inventory

| Status | At origin/main `74bd0c84` |
| --- | --- |
| Implemented | OpenAI-compatible adapter; ADR-146 pricing and allow policy; AI-OPS01 PostgreSQL reservations, per-tenant limits, cooldown and token ledger; AI-INT02 grounded action plans and evidence validation; deterministic rewrite acceptance and recheck; independent feature flags and offline quality gates. |
| Partial | Existing adapter always included temperature. The legacy judge could lower a MEDIUM finding and the bulk interface could request rewrites automatically. The design evidence endpoint had no contextual action in React. |
| Missing | Custom gateway configuration and readiness, isolated staging command, strict gateway usage checks, and an explicit single-row rewrite action. |

## Offline evaluation

Normal CI uses the loopback HTTP adapter fixture and scripted model replies. Existing labels and golden JSON remain in [the unified evaluation index](../../eval/ai/README.md). New synthetic coverage includes descriptive and brand uses of Apple and Champion, Delta in two contexts, generic language and injected instructions. The gateway check requires an exact two-field object, a valid synthetic evidence reference and the expected contextual class. A response with a hallucinated extra field or unsupported evidence cannot pass the gate.

The staging audit records separate JSON, schema, evidence and classification rejection categories. Use the token-anomaly events separately from those categories. The production evidence checks, rewrite safety tests and trademark tests cover unsupported evidence, unsafe proposals and downgrade prevention. The app rewrite tests exercise the order of scan, opt-in request, and deterministic recheck. The adapter tests cover timeout, malformed JSON and token anomalies. Runtime and context integration tests cover deterministic fallback and workspace isolation.

## Optional live compatibility command

Run from an isolated staging installation with a disposable PostgreSQL database and the dedicated gateway key injected in the process environment; [the staging pilot](../ops/ai-staging-pilot.md) sets one up. Both live jobs refuse a database that holds clients, accounts, listings or checks. This one sends one inference request. Obtain explicit authorization for the fixture and spending before running it.

```bash
export LISTING_GUARD_LLM_CUSTOM_ENABLED=true
export LISTING_GUARD_LLM_CUSTOM_BASE_URL=https://codex-api.2007.stream/v1
export LISTING_GUARD_LLM_CUSTOM_MODEL=gpt-6.3-astra:medium
export LISTING_GUARD_LLM_FREE_ONLY=true
java -jar api/target/listing-guard-api.jar \
  --spring.profiles.active=ai-custom-staging \
  --run-custom-synthetic=APPLE_FRUIT
```

Other fixture names are `APPLE_BRAND`, `CHAMPION_DESCRIPTIVE`, `CHAMPION_BRAND`, `DELTA_DESCRIPTIVE`, `DELTA_AMBIGUOUS`, `GENERIC` and `INJECTION`. The command accepts a fixture name only. One request can fail if the preceding response consumed the minute budget or triggered cooldown. Run the command again only after reviewing that outcome and available budget.

Record the UTC time, fixture ID, sanitized outcome and latency. Read counts, p50/p95, and only provider-reported token counts from [the metrics SQL](../../scripts/llm-runtime-metrics.sql). Compare the observed outcome with the known fixture fields. Estimate a rate only from completed, comparable runs. There is no live Listing Guard benchmark result for this gateway yet.

## Model evaluation (AI-INT04)

`api/src/main/resources/ai-eval/v3/cases.json` holds 82 synthetic cases in six tasks: keyword context, risk explanation (Vietnamese), trademark context judge, listing context, policy citation and rewrite suggestion. Twelve of them are the screening. Their expected answers stay with the scorer and are never part of a model's input. The cases are generated and labelled by their author: they are not a human-adjudicated holdout and change no golden label. The loopback and scripted tests of the set and of the job run in CI ([index](../../eval/ai/README.md)); a live run never does.

The job runs one approved plan (cases times models) through the managed runtime and its ledger, one request at a time, once each:

```bash
java -jar api/target/listing-guard-api.jar --spring.profiles.active=ai-custom-staging \
  --run-custom-evaluation=screening --eval-approval=/path/approval.json --eval-output=/path/report
```

| Option | Meaning |
| --- | --- |
| `--run-custom-evaluation` | `screening` or `full`. |
| `--eval-approval` | The approval file, kept outside the repository. Required. |
| `--eval-output` | An empty folder; default `ai-eval-report`. |
| `--eval-models`, `--eval-cases` | Comma lists that narrow the approved models and the suite. |

The approval file has exactly these members: `approvedBy`, `approvedOn` (a UTC date, today or the seven days before), `gateway` (the configured base URL), `syntheticInputsOnly` and `unverifiedPricingAccepted` (both `true`), `models`, `suites`, `maxRequests` (1 to 800), `maxTokens` (1 to 2,000,000, reserved as estimated input plus output ceiling), `requestsPerMinute` (1 to 6; use 2, the account's limit is unknown) and `keepAnswersForReview`. [The staging pilot](../ops/ai-staging-pilot.md) shows one. Nothing is sent when the file does not allow the run, the plan is larger than `maxRequests`, the output folder already holds a run or the database is not disposable. The run stops on a refused or rate-limited account, three transport failures in a row, the token budget, a refusal of the runtime or a stop signal, and keeps a report of what it did.

For one model the twelve screening cases reserve about 11,000 tokens and all 82 about 73,000. The job counts the larger of the reservation and what the gateway reports, and this gateway has reported far more than the estimate, so leave room: 150,000 for a screening of three models.

The report is `report.md` (one line per model and task), `results.csv` and `results.jsonl` (one line per request). It keeps transport, truncation, JSON and schema validity, acceptance as the application would accept, classification, evidence, unsupported legal claims, rewrite safety with the deterministic recheck, injected instructions, the application's time limit, token anomalies, latency, the served model and reported usage apart. A timeout or a refusal counts as neither right nor wrong, a dash is something not measured, p95 needs 20 answered requests and p99 needs 100. Vietnamese explanations and English rewrites still need a person: `keepAnswersForReview` writes the synthetic answers to `answers-for-review.jsonl`. No run changes a route or a default, and no result lifts the [AI-RISK02 NO-GO](../quality/trademark/data-quality.md).
