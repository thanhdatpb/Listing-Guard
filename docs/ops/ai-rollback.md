# AI rollback

Set the flags in the deployment's secret/configuration source so the change persists across restarts. Remove the staging gateway key from any production configuration. The deterministic scanner, listing rules and verified evidence remain available when LLM features are disabled.

For an immediate application-level disable, recreate the API with the flags off. Clear the context tenant list and disable a separately configured policy analyzer if it is running. Verify health and repeat the known deterministic synthetic check in the release runbook.

```bash
cd ~/listing-guard
LISTING_GUARD_LLM_CUSTOM_ENABLED=false LISTING_GUARD_LLM_CUSTOM_KEY= \
LISTING_GUARD_LLM_ENABLED=false LISTING_GUARD_LLM_JUDGE_ENABLED=false \
LISTING_GUARD_LLM_REWRITE_ENABLED=false LISTING_GUARD_LLM_CONTEXT_TENANTS= \
LISTING_GUARD_ANALYZER_ENABLED=false \
  docker compose --profile prod up -d --no-deps --force-recreate api
docker compose --profile prod exec -T api curl --fail --silent http://127.0.0.1:8080/health
```

For an image rollback, set `PREVIOUS_TAG` to the recorded tag and persist the disabled flags above before recreating the service. Keep the applied Flyway versions (V131 only adds two nullable columns) and the quota ledger.

```bash
cd ~/listing-guard
LISTING_GUARD_VERSION="$PREVIOUS_TAG" docker compose --profile prod pull api
LISTING_GUARD_VERSION="$PREVIOUS_TAG" docker compose --profile prod up -d --no-deps api
docker compose --profile prod exec -T api curl --fail --silent http://127.0.0.1:8080/health
docker compose --profile prod ps api
```

Stop the staging job separately and remove its credential from the staging secret source. Review previous reservations before rerunning any timed-out call.
