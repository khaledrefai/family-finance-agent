-- Move a family to Family Plus or back to Free, found by any of its members' usernames.
-- Run on the server:  cd ~/ffa/current && COMPOSE_PROJECT_NAME=ffa ./deploy.sh plan <username> plus|free
-- There is no payment step yet, so the app owner does this by hand. The demo family is always Family Plus.
\set ON_ERROR_STOP on
UPDATE family f SET plan = upper(:'plan')
FROM member m WHERE m.family_id = f.id AND m.username = :'who'
RETURNING f.name AS family, f.plan;
