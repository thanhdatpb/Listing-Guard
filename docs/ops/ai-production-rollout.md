# AI production rollout

The supplied VPS snapshot was 4 vCPU, 7.8 GiB RAM, API limit 2 GiB, PostgreSQL limit 3 GiB, deployed commit `74bd0c84`, Flyway V130 and API health UP. Reconfirm these before deployment. The release with AI-INT04 adds V131, two nullable columns on `llm_attempt`. The current gateway is eligible for synthetic staging only ([ADR-148](../adr/ADR-148-ai-usage-routing-and-staging-evaluation.md)). Keep the production custom flag off and the key empty.

## Stage and decide

- Verify compatibility with approved synthetic fixtures on [an isolated staging stack](ai-staging-pilot.md) using [the staging commands](../ai/provider-evaluation.md). Check the number of POSTs, schema refusals, latency, reported token anomalies and the deterministic fallback. Start with one job at a time, a reduced daily cap and zero automatic retries.
- Confirm the upstream identity and model revision, quota, input/output accounting, price and billing enforcement directly with the provider. Confirm data retention, training use, subprocessors and terms for the intended data. A future route change needs reviewed evidence for free-only eligibility and approval for any real data.
- Keep normal production inference on the existing free-only and workspace privacy settings. Enable the independent judge and rewrite flags only for an approved existing provider and scoped pilot. Use the managed runtime with concurrency 2, at most one attempt, global daily cap 30 and a lower per-tenant cap when the pilot requires it. Preserve any stricter existing value.
- Review the admin overview, [ledger metrics](../../scripts/llm-runtime-metrics.sql) with a read-only role, and `com.thanhdatpb.listingguard.audit.llm` for cooldown, skips, timeout and fallback. A local health response does not require a working provider.

## Operator commands after an approved image is published

Run from the deployment directory using the configured Compose files. Set `RELEASE_TAG` to the approved immutable image tag. Record the currently deployed image and leave the existing PostgreSQL and sidecar services running.

```bash
cd ~/listing-guard
docker compose --profile prod images api
docker compose --profile prod config --quiet
LISTING_GUARD_VERSION="$RELEASE_TAG" LISTING_GUARD_LLM_CUSTOM_ENABLED=false \
  docker compose --profile prod pull api
LISTING_GUARD_VERSION="$RELEASE_TAG" LISTING_GUARD_LLM_CUSTOM_ENABLED=false \
  docker compose --profile prod up -d --no-deps api
docker compose --profile prod exec -T api curl --fail --silent http://127.0.0.1:8080/health
docker compose --profile prod ps api
```

Use the same approved tag in deployment management after health verification. Follow [rollback](ai-rollback.md) if health or deterministic verification regresses.
