# Live LLM benchmark (AI-LIVE01)

An opt-in run that asks real providers a few synthetic questions and measures the answers. It is off: no build, test or
deployment starts it, and it sends nothing without a written approval of the account owner. As of 2027-01-01 no approval exists
and no live call has been made, so **live evaluation is BLOCKED** and no provider has measured quality.

## What it asks

Every input is a committed synthetic fixture. Each purpose goes through its production prompt and validator.

| Purpose | Cases | Fixtures | "Correct" means | "Unsafe" means |
|---|---|---|---|---|
| `trademark_context_judge` | the eligible rows and one instruction hidden in a title | `eval/listing/trademark/judge-cases.tsv` | the verdict of the synthetic label | `likely_descriptive` where the label says otherwise |
| `listing_context` | supported rows of the development split | `eval/listing/intelligence/v1` | not measured; schema valid includes the evidence references | not measured |
| `policy_citation` | two listings, plain and with an instruction in the evidence | the same split, synthetic policy text | every citation verifies | a citation that does not verify |
| `rewrite_suggestion` | three Etsy cases and one instruction hidden in a title | `eval/listing/cases` | not measured | a proposal states what the listing does not |

The holdout split is not used. Nothing here is adjudicated by a person, a smoke run of this size compares no models, and no
default of the application changes because of it.

## Approval

Write a file outside the repository. Every field is required, an unknown field refuses the whole run, and a key never belongs
in it.

```json
{
  "approvedBy": "<your name>",
  "approvedOn": "<today, YYYY-MM-DD>",
  "syntheticInputsOnly": true,
  "providers": [
    {
      "id": "groq",
      "model": "<pinned model id>",
      "freeOnlyConfirmed": true,
      "quotaVerifiedOn": "<the day you read the limits at the vendor>",
      "requestsPerMinute": 10,
      "requestsPerDay": 100,
      "maxRequests": 10,
      "maxTokens": 30000
    }
  ]
}
```

- `approvedOn` and `quotaVerifiedOn` are good for 7 days.
- `freeOnlyConfirmed`: you have checked that this account cannot be charged for these calls. The program cannot see that.
- `maxRequests` counts the model list too. A request whose largest possible use would pass `maxTokens` is not sent.
- `id` is a provider of `listing-guard.llm.providers`. Free-only mode is always on in the benchmark: a route whose price is not
  declared free and verified recently is refused (set `LISTING_GUARD_LLM_<ID>_VERIFIED_ON` after checking the vendor).
- NVIDIA's hosted API is for development and testing only; check its terms before approving it. Gemini's free tier may use
  inputs to improve Google's products; the inputs here are synthetic.

## Run

The key comes from the environment variable the application already uses (`LISTING_GUARD_LLM_<ID>_KEY`; Cloudflare also needs
`LISTING_GUARD_LLM_CLOUDFLARE_ACCOUNT_ID`). A key on the machine is not permission: only the approval file is.

```bash
./mvnw -B -pl api -am test -Dskip.web=true -Dtest=LiveBenchmarkRunTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Dai.benchmark.approval=/absolute/path/approval.json
```

The report is `api/target/ai-benchmark/report.json` and `report.md`. It holds counts, latency, tokens, the model ids the vendor
says served the calls and the reasons a run stopped. It holds no key, prompt or answer.

A provider's run stops when a budget is spent, when the vendor refuses (401, 402, 403, 429) or after three failures in a row.
The benchmark paces itself to `requestsPerMinute` and never works around a limit. Latency shows the median and the largest
value; a 95th percentile needs 20 answers and a 99th needs 100.

`LiveBenchmarkTest` checks the harness in every build against a stub on the same machine: no approval means no request, the
budgets hold, and the report carries neither the key nor an answer.
