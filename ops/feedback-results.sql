-- The parents' interview answers and the app feedback, for the pitch deck's validation slide. Demo family left out.
-- Run on the server:  cd ~/ffa/current && COMPOSE_PROJECT_NAME=ffa ./deploy.sh feedback
-- The same numbers are on /parent/feedback/results for the usernames in FEEDBACK_ADMINS.
\pset footer off

\echo '== Interviews: would you pay, and up to how much a month (AED, per family; 49 = 49 or more) =='
SELECT i.would_pay, i.max_monthly_aed, count(*) AS parents
FROM parent_interview i JOIN family f ON f.id = i.family_id WHERE NOT f.is_demo
GROUP BY ROLLUP (i.would_pay, i.max_monthly_aed) ORDER BY 1, 2;

\echo '== Headline: parents, families, would pay AED 19+ (Family Plus), recommend score =='
SELECT count(*)                                                                        AS parents,
       count(DISTINCT i.family_id)                                                      AS families,
       round(100.0 * avg((i.would_pay <> 'NO' AND i.max_monthly_aed >= 19)::int))       AS pay_19_or_more_pct,
       round(100.0 * (avg((i.recommend >= 9)::int) - avg((i.recommend <= 6)::int)))     AS nps,
       round(avg(i.recommend), 1)                                                       AS avg_recommend
FROM parent_interview i JOIN family f ON f.id = i.family_id WHERE NOT f.is_demo;

\echo '== Most useful part, and how they keep track today =='
SELECT 'most useful' AS question, most_useful AS answer, count(*) FROM parent_interview i
  JOIN family f ON f.id = i.family_id WHERE NOT f.is_demo GROUP BY 2
UNION ALL
SELECT 'track today', track_today, count(*) FROM parent_interview i
  JOIN family f ON f.id = i.family_id WHERE NOT f.is_demo GROUP BY 2
ORDER BY 1, 3 DESC;

\echo '== Quick ratings (parents 1-5; kids: 1 = not really, 3 = OK, 5 = love it) =='
SELECT a.role, count(*) AS ratings, round(avg(a.rating), 1) AS average
FROM app_feedback a JOIN family f ON f.id = a.family_id WHERE NOT f.is_demo GROUP BY a.role;

\echo '== Words: hardest part, worth paying for, comments (newest first) =='
SELECT 'hardest part' AS what, hardest_part AS said FROM parent_interview i JOIN family f ON f.id = i.family_id
  WHERE NOT f.is_demo AND hardest_part IS NOT NULL
UNION ALL
SELECT 'worth paying for', worth_paying_for FROM parent_interview i JOIN family f ON f.id = i.family_id
  WHERE NOT f.is_demo AND worth_paying_for IS NOT NULL
UNION ALL
SELECT 'comment (' || lower(a.role) || ', ' || a.rating || ')', a.comment FROM app_feedback a
  JOIN family f ON f.id = a.family_id WHERE NOT f.is_demo AND a.comment IS NOT NULL;
