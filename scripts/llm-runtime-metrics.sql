-- Run against the operational database with a read-only role. No tenant IDs or payloads are returned.
WITH today AS (
    SELECT * FROM llm_attempt WHERE usage_day = (statement_timestamp() AT TIME ZONE 'UTC')::date
)
SELECT purpose, provider_id, model,
       count(*) AS reservations,
       count(*) FILTER (WHERE outcome NOT IN ('UNSENT', 'RESERVED')) AS settled_attempts,
       -- The provider answered. A timeout, a cancellation or a transport error leaves it unknown whether the request was processed.
       count(*) FILTER (WHERE outcome IN ('OK', 'RATE_LIMIT', 'INVALID_OUTPUT', 'REFUSED', 'TRUNCATED')) AS confirmed_requests,
       count(*) FILTER (WHERE outcome = 'OK') AS successes,
       count(*) FILTER (WHERE outcome NOT IN ('OK', 'UNSENT', 'RESERVED')) AS failures,
       round(100.0 * count(*) FILTER (WHERE outcome = 'OK') /
           nullif(count(*) FILTER (WHERE outcome NOT IN ('UNSENT', 'RESERVED')), 0), 2) AS success_pct,
       round(100.0 * count(*) FILTER (WHERE outcome NOT IN ('OK', 'UNSENT', 'RESERVED')) /
           nullif(count(*) FILTER (WHERE outcome NOT IN ('UNSENT', 'RESERVED')), 0), 2) AS failure_pct,
       max(reserved_at + elapsed_ms * interval '1 millisecond') FILTER (WHERE outcome = 'OK') AS last_success_approx,
       count(*) FILTER (WHERE outcome = 'RESERVED') AS pending_or_interrupted_settlement,
       count(*) FILTER (WHERE input_tokens IS NULL AND outcome <> 'UNSENT') AS unknown_token_usage,
       count(*) FILTER (WHERE outcome = 'TIMEOUT') AS timeouts,
       count(*) FILTER (WHERE outcome = 'CANCELLED') AS cancelled,
       count(*) FILTER (WHERE route_position > 1) AS fallback_reservations,
       round(100.0 * count(*) FILTER (WHERE outcome = 'TIMEOUT') / count(*), 2) AS timeout_pct_of_reservations,
       round(100.0 * count(*) FILTER (WHERE route_position > 1) / count(*), 2) AS fallback_pct_of_reservations,
       percentile_cont(0.5) WITHIN GROUP (ORDER BY elapsed_ms) FILTER (WHERE outcome <> 'UNSENT') AS p50_ms,
       percentile_cont(0.95) WITHIN GROUP (ORDER BY elapsed_ms) FILTER (WHERE outcome <> 'UNSENT') AS p95_ms,
       sum(estimated_input_tokens) FILTER (WHERE outcome <> 'UNSENT') AS estimated_input_tokens,
       sum(max_output_tokens) FILTER (WHERE outcome <> 'UNSENT') AS output_token_ceiling,
       sum(input_tokens) AS provider_reported_input_tokens,
       sum(output_tokens) AS provider_reported_output_tokens,
       sum(estimated_usd) FILTER (WHERE outcome <> 'UNSENT') AS estimated_usd,
       count(confirmed_usd) AS confirmed_cost_reports,
       sum(confirmed_usd) AS reported_usd,
       sum(reasoning_tokens) AS reasoning_tokens,
       count(*) FILTER (WHERE outcome = 'RATE_LIMIT') AS rate_limited,
       count(*) FILTER (WHERE outcome = 'INVALID_OUTPUT') AS invalid_output,
       count(*) FILTER (WHERE outcome = 'TRUNCATED') AS truncated,
       -- Codes of what was wrong: over the asked limit, usage that does not add up, another model served, or refused by the feature.
       count(anomaly) AS anomalies,
       count(*) FILTER (WHERE output_tokens > max_output_tokens) AS output_over_asked_limit,
       (SELECT u.requests FROM llm_usage u WHERE u.provider_id = today.provider_id
         AND u.usage_day = (statement_timestamp() AT TIME ZONE 'UTC')::date) AS provider_budget_used,
       count(*) FILTER (WHERE http_status IN (401, 402, 403)) AS account_refusals,
       count(*) FILTER (WHERE http_status >= 500) AS server_errors,
       -- Not null while the route is waiting after a refusal.
       (SELECT r.cool_until FROM llm_provider_runtime r
        WHERE r.provider_id = today.provider_id AND r.cool_until > statement_timestamp()) AS cooling_until
FROM today
GROUP BY purpose, provider_id, model
ORDER BY purpose, provider_id, model;
