# Custom OpenAI-compatible gateway

The configured gateway is `https://codex-api.2007.stream/v1`. The initial model is `gpt-6.3-astra:medium`. Price, quota, retention and upstream model identity are **UNVERIFIED**. The route policy excludes this gateway from API inference, including when an operator configures the host in a generic provider entry. The staging jobs use a dedicated account and send built-in synthetic fixtures only, through the AI-OPS01 runtime: one smoke request, or an approved evaluation run ([provider evaluation](provider-evaluation.md)).

## Configuration

| Variable | Default | Staging use |
| --- | --- | --- |
| `LISTING_GUARD_LLM_CUSTOM_ENABLED` | `false` | Explicit opt-in |
| `LISTING_GUARD_LLM_CUSTOM_BASE_URL` | empty | Set the HTTPS URL above. A trailing slash is accepted. |
| `LISTING_GUARD_LLM_CUSTOM_KEY` | empty | Inject a dedicated staging credential as an environment secret. |
| `LISTING_GUARD_LLM_CUSTOM_MODEL` | `gpt-6.3-astra:medium` | Use the observed identifier for the pilot. |
| `LISTING_GUARD_LLM_CUSTOM_JSON_MODE` | `false` | Enable only after separately verifying `response_format`. |
| `LISTING_GUARD_LLM_CUSTOM_TEMPERATURE` | empty | Omit the parameter by default. Test an explicit value from 0 to 2 separately. |
| `LISTING_GUARD_LLM_CUSTOM_CONNECT_TIMEOUT` | `5s` | Range 50 ms to 5 s |
| `LISTING_GUARD_LLM_CUSTOM_REQUEST_TIMEOUT` | `30s` | Range 50 ms to 30 s. The runtime's shorter deadline still applies. |
| `LISTING_GUARD_LLM_CUSTOM_REQUESTS_PER_DAY` | `30` | Override with 1 to 30. The lower shared runtime limit still applies. |
| `LISTING_GUARD_LLM_CUSTOM_REQUESTS_PER_MINUTE` | `2` | Override with 1 or 2. The staging profile defaults to two local workers. |

The evaluation job takes its request, token and minute limits from its approval file; the two `REQUESTS_PER_*` variables above limit the smoke request. Each job has one endpoint, a single attempt and no answer cache. The PostgreSQL ledger shares daily and minute limits and provider cooldown across jobs connected to the same staging database. Each job uses one in-flight worker. Run at most two staging jobs concurrently. Existing workspace budgets and privacy rules apply to existing production routes. The staging job has no workspace identity or access to workspace content through the inference path.

Supply the key through your staging secret manager or an environment file readable only by the staging service account. Leave the production key empty. From the authorized admin overview, an enabled configuration shows missing key, invalid settings, or blocked because pricing is unverified. This status reflects local settings. While AI is on, the overview also lists the routes of each purpose with their state and the last seven days' use per model from the signed-in company's own ledger ([ADR-148](../adr/ADR-148-ai-usage-routing-and-staging-evaluation.md)). Consult the attempt ledger of the staging database for the results of a staging job.

## Compatibility

| Surface | Status |
| --- | --- |
| `GET /models` | The supplied VPS smoke observed 200 and 20 identifiers. Only the named model has observed inference results. |
| `POST /chat/completions` | The supplied smoke observed 200 and about 6.14 s. The adapter uses Bearer auth, separate system and user messages, a colon-delimited model identifier, `max_tokens` and non-streaming responses. |
| `POST /responses` | The supplied smoke observed 200 and about 4.16 s. The application uses Chat Completions exclusively. |
| Temperature / JSON mode | Gateway behavior remains unverified. Both options are omitted by default. |
| Usage | The supplied smoke reported 1,320 input and 484 output tokens, despite a limit of 256. This path rejects a reported output above its ceiling, inconsistent usage totals and another served model, and records the reason in the ledger (`OUTPUT_OVER_LIMIT`, `INCONSISTENT_USAGE`, `SERVED_MODEL_MISMATCH`). Missing usage is represented as unknown. |
| Errors | Blank or missing choices, malformed JSON, timeouts, non-2xx statuses and redirects fail closed. Redirects are never followed. |

See [evaluation](provider-evaluation.md) and [production rollout](../ops/ai-production-rollout.md).
