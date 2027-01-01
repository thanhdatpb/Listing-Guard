# AI-INT03 checkpoint

Task: AI-INT03, multi-provider AI, quality hardening and production readiness.

- Starting `main`: `23f69e10bfbd4d25d61f7c84d5c77eb2135451c5` (#396 merged). Latest `main` seen: `7de2a468` (#398). The maintainer
  merges; this work merges nothing.
- Readiness of the next stage: [Copilot and Agent readiness](../architecture/copilot-readiness.md) (package E).
- Verification command of every package: `./mvnw -B verify -Dtm.risk02=true` (a superset of `./mvnw -B verify`) and
  `python scripts/ai-eval.py --reports-only` on its reports.

## Packages

| Package | Branch | Base | State |
|---|---|---|---|
| A, AI-PROV01 | `feature/ai-provider-gateway` | `main` | [#397](https://github.com/thanhdatpb/Listing-Guard/pull/397) merged by the maintainer (`765122bb`), CI green |
| B, AI-QA03 | `feature/ai-quality-hardening` | `main` | [#398](https://github.com/thanhdatpb/Listing-Guard/pull/398) merged by the maintainer (`7de2a468`), CI green |
| C, AI-LIVE01 | `feature/ai-live-evaluation` | `main` | [#399](https://github.com/thanhdatpb/Listing-Guard/pull/399) open, not merged; live status **BLOCKED** |
| D, AI-DATA01 | `feature/ai-trademark-data-quality` | `main` | [#400](https://github.com/thanhdatpb/Listing-Guard/pull/400) open, not merged |
| E, readiness | `docs/ai-next-stage-readiness` | `main` | documents only; the pull request that adds this file |

## A, AI-PROV01 (ADR-146, migration V130)

- Commits `082a50ea`, `131a6904`.
- NVIDIA (development only) and OpenRouter (`:free` models only), both off; free-only mode on by default; typed route policy;
  vendor request rules; shared account quota and token budgets; 401, 402 and 403 pause a route and its account.
- Local: 18,234 Java tests, 0 failed, 37 skipped; 365 web tests; `ai-eval` 9 entries PARTIAL, none failed or left out; 318 files
  of links OK.
- CI on #397: `build`, `image`, `ai-sidecar-image`, `ai-sidecar-test`, `Analyze Java` and `Web V3` passed.
- Not verified: no live call to any provider; embeddings are outside free-only mode; whether an account can be billed cannot be seen.

## B, AI-QA03 (ADR-147, no migration)

- Commits `6d5175a6`, `3f9bb2af`, `906eff2e`, and `c4c2288a`, which merges `main` after #397 (conflicts only in
  `docs/agent/status.md` and `docs/releases/unreleased.md`, both entries kept).
- A strict check asks no model; a judge reason or a rewrite cannot claim what only a register or a lawyer knows; every role and
  membership state tries each listing-deciding write; the evaluation manifest separates six kinds of evidence.
- Local, on the merged tree: 18,258 Java tests, 0 failed, 37 skipped; 365 web tests; `ai-eval` 6 tracks PARTIAL, risk discovery
  NO-GO, all 8 gates PASS; the real provider, human holdout and production resource kinds are BLOCKED.
- CI on #398: `build`, `image`, `ai-sidecar-image`, `ai-sidecar-test`, `Analyze Java` and `Web V3` passed.

## C, AI-LIVE01 (no migration)

- Commits `33de8411`, `5ae3542c`, and `480e85c7`, which merges `main` after #398 (conflict only in `docs/agent/status.md`, both
  entries kept).
- An opt-in benchmark of the configured routes, off by default. It runs only with an approval file that names the provider, the
  pinned model, the free-only condition, the day the quota was read and a request and token budget. Inputs are committed
  synthetic fixtures; the report holds no key, prompt or answer.
- Local, on the merged tree: 18,271 Java tests, 0 failed, 38 skipped (the live run is one of them); 365 web tests; `ai-eval`
  exit 0.
- CI on #399 passed at `5ae3542c`; the run on `480e85c7` was still going when this was written.
- **No live call was made**, so no provider is measured. The steps are in `docs/llm-live-benchmark.md` of #399.
- Left for a later change: `LiveBenchmarkTest` is not listed in `eval/ai/manifest.json`.

## D, AI-DATA01 (no migration)

- Commits `80ff2c37`, `6644b3c1`. Tests and one document (`docs/quality/trademark/data-quality.md` of #400); no scoring,
  ruleset or catalog change.
- Of the 155 "Cần sửa ngay" listings the baseline misses (ruleset 12n, 102-mark reference register), 124 name a mark the
  register does not hold, 21 are reported below the level, 5 are spacing or digits, 4 sound alike and 1 is printed text only. 16
  of the 184 counted as found are caught only because `Shell` matches phone-case shells. Synthetic sets, not production accuracy.
- Local: 18,236 Java tests, 0 failed, 37 skipped; 365 web tests; `ai-eval` exit 0.
- CI on #400: `build`, `image`, `ai-sidecar-image`, `ai-sidecar-test`, `Analyze Java` and `Web V3` passed.

## Provider configuration (placeholders only)

Nothing is on by default. A route is used only when the client is enabled, the provider has a key, its price is declared free and
was verified within 180 days.

```properties
LISTING_GUARD_LLM_ENABLED=true
LISTING_GUARD_LLM_FREE_ONLY=true
LISTING_GUARD_LLM_RUNTIME_ENABLED=true
LISTING_GUARD_LLM_GROQ_KEY=<key from your secret store>
LISTING_GUARD_LLM_GROQ_VERIFIED_ON=<YYYY-MM-DD you checked the price>
# OpenRouter: off until turned on
LISTING_GUARD_LLM_OPENROUTER_ENABLED=true
LISTING_GUARD_LLM_OPENROUTER_MODEL=<vendor/model:free>
LISTING_GUARD_LLM_OPENROUTER_KEY=<key from your secret store>
LISTING_GUARD_LLM_OPENROUTER_VERIFIED_ON=<YYYY-MM-DD>
```

`*_LISTING_TEXT_ALLOWED` stays `false` until the provider's terms were read.

## Security decisions

- No AI output lowers a level that publication depends on (ADR-147, package B); every new integration is off by default.
- A key is never printed, persisted in a report or sent to a browser. Free-only is the default; a blocked route is never built.
- No permission was added.

## Decision per track

| Track | Status |
|---|---|
| Provider gateway and free-only routing | Merged and tested offline; no live call, so vendor behaviour is not verified |
| Strict-check isolation and listing-write authorization | PASS on offline and scripted-model tests (#398) |
| Live quality of any model | BLOCKED: no owner approval, no live call |
| Human-adjudicated holdout and production resource use | BLOCKED: neither exists |
| Risk discovery signals (AI-RISK02) | NO-GO, unchanged |
| Copilot or Agent for real tenants | NO-GO until quality, authorization and provider gates pass |

## Next command

```bash
gh pr list --repo thanhdatpb/Listing-Guard
# in a branch that conflicts after another one merged:
git fetch origin main && git merge origin/main && ./mvnw -B verify -Dtm.risk02=true
```
