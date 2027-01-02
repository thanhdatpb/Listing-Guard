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

Run from an isolated staging installation with a disposable PostgreSQL database and the dedicated gateway key injected in the process environment. This sends one inference request. Obtain explicit authorization for the fixture and spending before running it.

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
