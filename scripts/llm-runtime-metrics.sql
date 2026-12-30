-- Run against the operational database with a read-only role. No tenant IDs or payloads are returned.
WITH today AS (
    SELECT * FROM llm_attempt WHERE usage_day = (statement_timestamp() AT TIME ZONE 'UTC')::date
)
SELECT purpose, provider_id,
       count(*) AS reservations,
       count(*) FILTER (WHERE outcome NOT IN ('UNSENT', 'RESERVED')) AS settled_attempts,
       count(*) FILTER (WHERE outcome = 'OK') AS successes,
       count(*) FILTER (WHERE outcome = 'RESERVED') AS pending_or_interrupted_settlement,
       count(*) FILTER (WHERE input_tokens IS NULL AND outcome <> 'UNSENT') AS unknown_token_usage,
       count(*) FILTER (WHERE outcome = 'TIMEOUT') AS timeouts,
       count(*) FILTER (WHERE outcome = 'CANCELLED') AS cancelled,
       count(*) FILTER (WHERE route_position > 1) AS fallback_reservations,
       round(100.0 * count(*) FILTER (WHERE outcome = 'TIMEOUT') / count(*), 2) AS timeout_pct_of_reservations,
       round(100.0 * count(*) FILTER (WHERE route_position > 1) / count(*), 2) AS fallback_pct_of_reservations,
       percentile_cont(0.5) WITHIN GROUP (ORDER BY elapsed_ms) FILTER (WHERE outcome <> 'UNSENT') AS p50_ms,
       percentile_cont(0.95) WITHIN GROUP (ORDER BY elapsed_ms) FILTER (WHERE outcome <> 'UNSENT') AS p95_ms,
       sum(input_tokens) AS confirmed_input_tokens,
       sum(output_tokens) AS confirmed_output_tokens,
       sum(estimated_usd) FILTER (WHERE outcome <> 'UNSENT') AS estimated_usd,
       count(confirmed_usd) AS confirmed_cost_reports,
       sum(confirmed_usd) AS reported_usd
FROM today
GROUP BY purpose, provider_id
ORDER BY purpose, provider_id;
