# AI staging pilot: the custom gateway on synthetic data

How to run the smoke request and the screening of the [custom provider](../ai/custom-provider.md) on an isolated,
disposable stack on the VPS (or any Docker host). It never touches production. Nothing here runs by itself, and every
live request needs the owner's approval first: the gateway's pricing is unverified, so treat it as paid.

The custom gateway stays out of production ([ADR-148](../adr/ADR-148-ai-usage-routing-and-staging-evaluation.md)): it
receives the synthetic fixtures only, never a listing, and the jobs refuse a database that holds clients, accounts,
listings or checks.

## What you need

- The owner's approval for this run: which models, how many requests, how many tokens.
- A gateway key made for this pilot only, revoked afterwards. Never paste it into a chat, a ticket or a file of the
  repository, and never add it to the production `.env`.
- Room on the host. Staging is capped at 1.5 GiB of memory (database 512 MiB, job 1 GiB) and 2 CPUs. On the last observed
  VPS (4 vCPU, 7.8 GiB, API limit 2 GiB, PostgreSQL limit 3 GiB) start only when `free -h` shows at least 2 GiB
  available, and not during an import, a catalog sync or a backup.

## 1. Check the running release

Read only; run it before and after the pilot.

```bash
cd ~/listing-guard
git log -1 --oneline
docker compose --profile prod ps
docker compose --profile prod images api
docker compose --profile prod exec -T api curl --fail --silent http://127.0.0.1:8080/health
docker compose --profile prod exec -T postgres sh -c \
  'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atc "select version from flyway_schema_history where success order by installed_rank desc limit 1"'
free -h && df -h /
```

## 2. Prepare staging

Staging has its own folder and checkout, so the production checkout does not change.

```bash
mkdir -p ~/lg-ai-staging/run && chmod 700 ~/lg-ai-staging
git clone https://github.com/thanhdatpb/Listing-Guard.git ~/lg-ai-staging/src
git -C ~/lg-ai-staging/src checkout <the commit to evaluate, AI-INT04 or later>
docker build -t listing-guard:ai-int04 ~/lg-ai-staging/src
```

The build compiles the application and needs memory and CPU for some minutes. Do it at a quiet time, or build on another
machine and copy the image: `docker save listing-guard:ai-int04 | ssh <host> docker load`.

## 3. Inject the key

```bash
cd ~/lg-ai-staging
umask 077
cat > ai-staging.env <<EOF
STAGING_IMAGE=listing-guard:ai-int04
STAGING_RUN_DIR=$HOME/lg-ai-staging/run
STAGING_UID=$(id -u)
STAGING_GID=$(id -g)
STAGING_DB_PASSWORD=$(openssl rand -hex 24)
EOF
read -rs -p 'Staging gateway key: ' key; echo
printf 'LISTING_GUARD_LLM_CUSTOM_KEY=%s\n' "$key" >> ai-staging.env
unset key

staging() { docker compose -f "$HOME/lg-ai-staging/src/deploy/compose.ai-staging.yml" --env-file "$HOME/lg-ai-staging/ai-staging.env" "$@"; }
staging config --quiet && staging up -d db
```

`read -rs` keeps the key off the screen and out of the shell history. Never run `staging config` without `--quiet`: it
prints the key. While a job runs, whoever can use Docker on the host can read its environment. Define `staging` again in
a new shell.

## 4. One synthetic smoke request

```bash
staging run --rm eval --run-custom-synthetic=APPLE_FRUIT
echo "exit=$?"
```

One request, one fixture. `exit=0` means the answer passed the exact-schema and classification check; otherwise the
message names the kind of failure. Do not repeat it in a loop. Wait at least one minute before the next step: the job
allows two requests a minute.

This gateway has reported more output tokens than asked (484 for a limit of 256 in an earlier smoke). Such an answer ends
as `INVALID_OUTPUT`, with `OUTPUT_OVER_LIMIT` in the ledger: that is the rule working, not a broken setup, and the
screening still scores what was answered.

## 5. The screening

Write the approval as the owner gave it. `approvedOn` is a UTC date, today or up to seven days ago (`date -u +%F`).

```bash
cat > ~/lg-ai-staging/run/approval.json <<'EOF'
{
  "approvedBy": "REPLACE_WITH_THE_APPROVER",
  "approvedOn": "REPLACE_WITH_THE_UTC_DATE_OF_APPROVAL",
  "gateway": "https://codex-api.2007.stream/v1",
  "syntheticInputsOnly": true,
  "unverifiedPricingAccepted": true,
  "models": ["gpt-6.3-astra:low", "gpt-5.4-mini", "claude-haiku-4-5"],
  "suites": ["screening"],
  "maxRequests": 40,
  "maxTokens": 150000,
  "requestsPerMinute": 2,
  "keepAnswersForReview": true
}
EOF
```

Twelve cases for three models are 36 requests. The ledger counts a UTC day's requests of this database together, so
`maxRequests` also has to hold the smoke request and any earlier run of the day: leave that room, or start a fresh
database (`staging down -v && staging up -d db`). A job stops before it would pass a limit, never after.

```bash
tmux new -s ai-staging      # at two requests a minute, 36 requests take at least 19 minutes; define staging() again inside
staging run --rm eval --run-custom-evaluation=screening \
  --eval-approval=/staging/approval.json --eval-output=/staging/report
echo "exit=$?"
```

The job sends one request at a time, once each. It stops on a refused or rate-limited account, three transport failures in
a row, the token budget, or Ctrl+C, and it writes what it has: `report.md`, `results.csv`, `results.jsonl` and (with
`keepAnswersForReview`) `answers-for-review.jsonl` in `~/lg-ai-staging/run/report`. A later run needs a new output folder.
Options: `--eval-models=a,b` and `--eval-cases=id,id` narrow a run; they never add a model the approval lacks. The full
suite (82 cases) needs its own approval with `"suites": ["full"]` and a budget for it:
[provider evaluation](../ai/provider-evaluation.md).

## 6. Read the runtime ledger

```bash
staging exec -T db psql -U staging -d staging -c "select reserved_at, purpose, provider_id, model, outcome, anomaly,
  http_status, input_tokens, output_tokens, reasoning_tokens, elapsed_ms from llm_attempt order by reserved_at"
staging exec -T db psql -U staging -d staging -x < ~/lg-ai-staging/src/scripts/llm-runtime-metrics.sql
```

A row that stays `RESERVED` is a request whose end was never recorded: it still counts against the day. Check with the
provider before sending it again.

## 7. Check CPU, memory and latency

While the job runs, from another shell:

```bash
docker stats --no-stream      # staging (lg-ai-staging-*) next to production
free -h
cd ~/listing-guard && docker compose --profile prod exec -T api \
  curl --silent --output /dev/null --write-out '%{http_code} %{time_total}s\n' http://127.0.0.1:8080/health
```

Gateway latency is in the report and in `elapsed_ms`. Stop the job (Ctrl+C) if production memory or latency gets worse.

## 8. Stop staging and remove the credentials

In this order; `down` still needs the env file.

```bash
staging down -v                          # containers, network and the throwaway database
shred -u ~/lg-ai-staging/ai-staging.env  # the key and the database password
docker image rm listing-guard:ai-int04
```

Then **revoke the key at the provider**: removing the file does not make it invalid. Keep `run/report` with the approval
file; delete `answers-for-review.jsonl` once it has been reviewed.

## 9. Roll back

Staging has its own Compose project, network and volume and no published port, so step 8 is the whole rollback.

A later production release that holds AI-INT04 rolls back like any other: `~/lg-update.sh rollback`, or
[AI rollback](ai-rollback.md). Its migration V131 only adds two nullable columns to `llm_attempt`; keep them and do not
restore the database for it. Keep the production custom flag off and its key empty.
