-- Agent performance from the live agent-run log: the numbers for the pitch deck's metrics slide.
-- Run on the server:  cd ~/ffa/current && COMPOSE_PROJECT_NAME=ffa ./deploy.sh metrics   (last 30 days)
-- Cost uses Claude Haiku 5.5 list prices (USD 0.10 in / 0.50 out per million tokens, Dec 2026); change the two
-- numbers in `price` if AGENTS_LLM_MODEL is another model. Hosting is not in it (one VPS for every family).
\pset footer off
\set days 30

\echo '== Each agent: runs, how often it finished, how often Claude answered, time and cost per run =='
WITH price AS (SELECT 0.10::numeric AS usd_in, 0.50::numeric AS usd_out),
runs AS (
    SELECT * FROM agent_run WHERE started_at > now() - make_interval(days => :days) AND status <> 'RUNNING'
)
SELECT agent,
       count(*)                                                                    AS runs,
       round(100.0 * avg((status = 'SUCCEEDED')::int), 1)                          AS finished_pct,
       round(100.0 * avg(coalesce(llm_used, false)::int), 1)                       AS claude_pct,
       percentile_cont(0.5) WITHIN GROUP (ORDER BY latency_ms)::int               AS median_ms,
       percentile_cont(0.9) WITHIN GROUP (ORDER BY latency_ms)::int               AS p90_ms,
       round(avg(coalesce(input_tokens, 0)))                                       AS avg_in_tokens,
       round(avg(coalesce(output_tokens, 0)))                                      AS avg_out_tokens,
       round(avg((coalesce(input_tokens, 0) * usd_in + coalesce(output_tokens, 0) * usd_out) / 1e6), 6)
                                                                                   AS usd_per_run
FROM runs, price
GROUP BY agent
ORDER BY runs DESC;

\echo '== Why the rule-based fallback answered instead of Claude =='
SELECT coalesce(fallback_reason, '(Claude answered)') AS reason, count(*) AS runs
FROM agent_run
WHERE started_at > now() - make_interval(days => :days) AND status <> 'RUNNING'
GROUP BY 1 ORDER BY 2 DESC LIMIT 10;

\echo '== Human input: what parents did with what the agents prepared =='
SELECT 'Weekly money check proposals' AS what, status, count(*) AS n
FROM agent_proposal WHERE created_at > now() - make_interval(days => :days) GROUP BY status
UNION ALL
SELECT 'Kids'' requests', status, count(*)
FROM spending_request WHERE created_at > now() - make_interval(days => :days) GROUP BY status
UNION ALL
SELECT 'Rules drafted by an agent', status, count(*)
FROM family_rule WHERE source = 'AGENT' AND created_at > now() - make_interval(days => :days) GROUP BY status
ORDER BY 1, 2;

\echo '== Tool calls the core refused (an agent asked for more than the member may do) =='
SELECT tool_name, status, count(*) AS n
FROM tool_execution
WHERE executed_at > now() - make_interval(days => :days) AND status <> 'OK'
GROUP BY 1, 2 ORDER BY 3 DESC LIMIT 10;
