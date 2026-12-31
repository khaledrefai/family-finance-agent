-- Demo family seed. Safe to run any number of times: it deletes the demo family and recreates it.
-- Runs automatically (Flyway repeatable migration) when the "demo" profile is active, and on demand
-- with `./deploy.sh reseed` before every recording.
--
-- All logins use the password: demo1234   (DEMO ONLY)
-- Dates are relative to today so the story always looks current.
--
--   Sara  (parent)  sara / demo1234
--   Omar  (parent)  omar / demo1234
--   Layla (13)      layla / demo1234   -> saving for headphones; asks for them, the jar pays first
--   Adam  (9)       adam / demo1234    -> peanut allergy, tries to buy peanut snacks

-- "Today" is today in the UAE, as in the app (ClockConfig). Without this, current_date is the database's date (UTC),
-- which from 20:00 to 24:00 UTC is a day behind the app: "DEWA due tomorrow" would read "due today", and the
-- core's tests would fail every evening. Reset at the end, so a pooled connection goes back to its own zone.
SET TIME ZONE 'Asia/Dubai';

-- Phones that said yes to notifications, and email addresses a parent typed in, survive a reseed (the member ids
-- are fixed), so there is no need to turn notifications on again before every recording.
DROP TABLE IF EXISTS keep_push;
DROP TABLE IF EXISTS keep_email;
CREATE TEMP TABLE keep_push AS
SELECT p.* FROM push_subscription p JOIN member m ON m.id = p.member_id
 WHERE m.family_id = '00000000-0000-0000-0000-00000000f001';
-- Claude/ChatGPT connections made with demo logins survive a reseed too, so a judge's connector keeps working
DROP TABLE IF EXISTS keep_oauth;
CREATE TEMP TABLE keep_oauth AS
SELECT g.* FROM oauth_grant g WHERE g.family_id = '00000000-0000-0000-0000-00000000f001';
CREATE TEMP TABLE keep_email AS
SELECT id, email FROM member WHERE family_id = '00000000-0000-0000-0000-00000000f001' AND role = 'PARENT';

-- Delete children before parents. Relying on ON DELETE CASCADE alone fails once a request has been approved
-- (approval -> member has no cascade, and Postgres can check it before the cascade reaches the approval).
DELETE FROM approval a USING spending_request r
 WHERE a.request_id = r.id AND r.family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM demo_wallet_entry e USING demo_wallet w
 WHERE e.wallet_id = w.id AND w.family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM source_document   WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM agent_run         WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM finding_decision  WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM family_rule       WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM saving_tip_decision WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM saving_tip_words  WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM outing_plan       WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM meal_plan         WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM demo_order        WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM home_need         WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM gold_holding      WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM gold_price        WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM silver_coin       WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM silver_jar        WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM silver_price      WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM fresh_start       WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM ledger_transaction WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM spending_request  WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM commitment        WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM income            WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM bucket_plan       WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM money_account     WHERE family_id = '00000000-0000-0000-0000-00000000f001';
DELETE FROM family WHERE id = '00000000-0000-0000-0000-00000000f001';

INSERT INTO family (id, name, currency, is_demo)
VALUES ('00000000-0000-0000-0000-00000000f001', 'The Haddad Family (demo)', 'AED', TRUE);

INSERT INTO member (id, family_id, display_name, role, age_band, username, password_hash, email) VALUES
 ('00000000-0000-0000-0000-0000000000a1', '00000000-0000-0000-0000-00000000f001', 'Sara',  'PARENT', 'ADULT',      'sara',  crypt('demo1234', gen_salt('bf', 10)), 'sara@demo.local'),
 ('00000000-0000-0000-0000-0000000000a2', '00000000-0000-0000-0000-00000000f001', 'Omar',  'PARENT', 'ADULT',      'omar',  crypt('demo1234', gen_salt('bf', 10)), 'omar@demo.local'),
 ('00000000-0000-0000-0000-0000000000c1', '00000000-0000-0000-0000-00000000f001', 'Layla', 'CHILD',  'TEEN_13_17', 'layla', crypt('demo1234', gen_salt('bf', 10)), NULL),
 ('00000000-0000-0000-0000-0000000000c2', '00000000-0000-0000-0000-00000000f001', 'Adam',  'CHILD',  'CHILD_6_9',  'adam',  crypt('demo1234', gen_salt('bf', 10)), NULL);

UPDATE member m SET email = k.email FROM keep_email k WHERE m.id = k.id AND k.email IS NOT NULL;
INSERT INTO push_subscription SELECT * FROM keep_push ON CONFLICT DO NOTHING;
INSERT INTO oauth_grant SELECT * FROM keep_oauth ON CONFLICT DO NOTHING;
DROP TABLE keep_oauth;
DROP TABLE keep_push;
DROP TABLE keep_email;

-- Parental consent for each child account (PDPL)
INSERT INTO consent (family_id, subject_member_id, granted_by_id, purpose)
SELECT '00000000-0000-0000-0000-00000000f001', c.id, '00000000-0000-0000-0000-0000000000a1', p.purpose
FROM (VALUES ('00000000-0000-0000-0000-0000000000c1'::uuid), ('00000000-0000-0000-0000-0000000000c2'::uuid)) AS c(id)
CROSS JOIN (VALUES ('CHILD_ACCOUNT'), ('AI_PROCESSING')) AS p(purpose);

-- ---------------------------------------------------------------- the money plan (week 2)
-- PROVISIONAL numbers, taken from the app mockups' sample family. khaled to confirm or correct them.
-- Amounts in fils: 2800000 = AED 28,000.

-- Income: Omar's fixed salary and Sara's commission (variable). Sara's planning base is worked out by the
-- engine from the last 6 months below: the average of the 3 lowest = AED 6,500.
INSERT INTO income (id, family_id, member_id, name, kind, amount_minor, frequency, next_on, status, source) VALUES
 ('00000000-0000-0000-0000-0000000001a2', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a2', 'Omar salary',     'FIXED',    2800000, 'MONTHLY', current_date + 20, 'ACTIVE', 'SEED'),
 ('00000000-0000-0000-0000-0000000001a1', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a1', 'Sara commission', 'VARIABLE',  750000, 'MONTHLY', current_date + 24, 'ACTIVE', 'SEED');

INSERT INTO income_receipt (income_id, received_on, amount_minor)
SELECT '00000000-0000-0000-0000-0000000001a1', (date_trunc('month', current_date) - make_interval(months => k))::date + 24, amt
FROM (VALUES (1, 980000), (2, 620000), (3, 740000), (4, 650000), (5, 1120000), (6, 680000)) AS r(k, amt);

-- Accounts and cards, typed in by hand (no bank links). The Visa's bill falls due before Omar's next pay,
-- so putting Layla's AED 300 headphones on it shows the card warning.
INSERT INTO money_account (id, family_id, owner_member_id, kind, label, last4, balance_minor, balance_as_of,
                           is_savings, limit_minor, statement_day, due_day) VALUES
 ('00000000-0000-0000-0000-0000000000e1', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a2', 'BANK',        'ENBD current',      '4821', 1165000, current_date,     FALSE, NULL,    NULL, NULL),
 ('00000000-0000-0000-0000-0000000000e2', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a1', 'BANK',        'ADCB savings',      '1093', 3260000, current_date,     TRUE,  NULL,    NULL, NULL),
 ('00000000-0000-0000-0000-0000000000e3', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a2', 'CREDIT_CARD', 'Omar''s Visa',      '7710',  595000, current_date - 1, FALSE, 2000000,
  extract(day FROM current_date + 1)::int, extract(day FROM current_date + 19)::int),
 ('00000000-0000-0000-0000-0000000000e4', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a1', 'CREDIT_CARD', 'Sara''s Mastercard', '3356', 135000, current_date - 1, FALSE, 1200000,
  extract(day FROM current_date + 3)::int, extract(day FROM current_date + 28)::int),
 ('00000000-0000-0000-0000-0000000000e5', '00000000-0000-0000-0000-00000000f001', NULL,                                   'CASH',        'Cash at home',      NULL,     65000, current_date,     FALSE, NULL,    NULL, NULL);

-- Commitments: rent in 4 cheques, school fees in 3 terms, the car loan, DEWA (an estimate, higher in summer),
-- du, and a forgotten subscription. Half of term 2 is already put aside; term 3 comes too soon after it, so March is a tight month.
INSERT INTO commitment (id, family_id, name, kind, amount_minor, frequency, next_due_on, remaining_count, status, source,
                        is_estimate, summer_amount_minor, reserved_minor, balance_left_minor, paid_from_account_id) VALUES
 ('00000000-0000-0000-0000-0000000002c1', '00000000-0000-0000-0000-00000000f001', 'Apartment rent',             'RENT',         3000000, 'CUSTOM',  current_date + 68, NULL, 'ACTIVE', 'SEED', FALSE, NULL,   2000000, NULL,    '00000000-0000-0000-0000-0000000000e1'),
 ('00000000-0000-0000-0000-0000000002c2', '00000000-0000-0000-0000-00000000f001', 'School fees',                'SCHOOL_FEES',  1500000, 'CUSTOM',  current_date + 72, NULL, 'ACTIVE', 'SEED', FALSE, NULL,    750000, NULL,    '00000000-0000-0000-0000-0000000000e1'),
 ('00000000-0000-0000-0000-0000000002c3', '00000000-0000-0000-0000-00000000f001', 'Car loan',                   'LOAN',          210000, 'MONTHLY', current_date + 22, 18,   'ACTIVE', 'SEED', FALSE, NULL,         0, 3840000, '00000000-0000-0000-0000-0000000000e1'),
 ('00000000-0000-0000-0000-0000000002c4', '00000000-0000-0000-0000-00000000f001', 'DEWA electricity and water', 'UTILITY',        90000, 'MONTHLY', current_date + 1,  NULL, 'ACTIVE', 'SEED', TRUE,  140000,      0, NULL,    '00000000-0000-0000-0000-0000000000e1'),
 ('00000000-0000-0000-0000-0000000002c5', '00000000-0000-0000-0000-00000000f001', 'du home and mobile',         'TELECOM',        45000, 'MONTHLY', current_date + 7,  NULL, 'ACTIVE', 'SEED', FALSE, NULL,         0, NULL,    '00000000-0000-0000-0000-0000000000e3'),
 ('00000000-0000-0000-0000-0000000002c6', '00000000-0000-0000-0000-00000000f001', 'Streaming bundle',           'SUBSCRIPTION',    5900, 'MONTHLY', current_date + 3,  NULL, 'ACTIVE', 'SEED', FALSE, NULL,         0, NULL,    '00000000-0000-0000-0000-0000000000e4');

INSERT INTO commitment_occurrence (commitment_id, due_on, amount_minor, label) VALUES
 ('00000000-0000-0000-0000-0000000002c1', current_date + 68,  3000000, 'Cheque 2 of 4'),
 ('00000000-0000-0000-0000-0000000002c1', current_date + 159, 3000000, 'Cheque 3 of 4'),
 ('00000000-0000-0000-0000-0000000002c1', current_date + 250, 3000000, 'Cheque 4 of 4'),
 ('00000000-0000-0000-0000-0000000002c1', current_date + 341, 3000000, 'Cheque 1 of 4, next contract'),
 ('00000000-0000-0000-0000-0000000002c2', current_date + 72,  1500000, 'Term 2'),
 ('00000000-0000-0000-0000-0000000002c2', current_date + 162, 1500000, 'Term 3'),
 ('00000000-0000-0000-0000-0000000002c2', current_date + 312, 1500000, 'Term 1, next year');

-- Budgets: the family's everyday money each month, and weekly pocket money per child
-- (Layla's AED 100 includes school canteen money).
INSERT INTO budget (family_id, member_id, category, period, limit_minor, bucket) VALUES
 ('00000000-0000-0000-0000-00000000f001', NULL, 'GROCERIES',     'MONTHLY', 300000, 'EVERYDAY'),
 ('00000000-0000-0000-0000-00000000f001', NULL, 'EATING_OUT',    'MONTHLY', 150000, 'FUN'),
 ('00000000-0000-0000-0000-00000000f001', NULL, 'ENTERTAINMENT', 'MONTHLY', 120000, 'FUN'),
 ('00000000-0000-0000-0000-00000000f001', NULL, 'TRANSPORT',     'MONTHLY', 100000, 'EVERYDAY'),
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c1', 'POCKET_MONEY', 'WEEKLY', 10000, 'EVERYDAY'),
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c2', 'POCKET_MONEY', 'WEEKLY',  6000, 'EVERYDAY');

-- What everyone eats, for the weekly dinner plan: the whole family eats halal, Layla doesn't like mushrooms.
-- Adam's peanut allergy is a family rule below, so it keeps both ask-to-buy and the dinner plan peanut-free.
INSERT INTO member_food_profile (member_id, family_id, halal, vegetarian, vegan, dislikes) VALUES
 ('00000000-0000-0000-0000-0000000000a1', '00000000-0000-0000-0000-00000000f001', true, false, false, ''),
 ('00000000-0000-0000-0000-0000000000a2', '00000000-0000-0000-0000-00000000f001', true, false, false, ''),
 ('00000000-0000-0000-0000-0000000000c1', '00000000-0000-0000-0000-00000000f001', true, false, false, 'mushrooms'),
 ('00000000-0000-0000-0000-0000000000c2', '00000000-0000-0000-0000-00000000f001', true, false, false, '');

-- Family rules, in the parents' own words (week 4: the agent drafts a rule from words like these, a parent turns it on).
-- Adam's allergy blocks anything whose name says peanut, and any food he asks for waits for a parent to check the label.
INSERT INTO family_rule (family_id, applies_to_member_id, kind, category, allergen, limit_minor, note, said, status, source, created_by, confirmed_by, confirmed_at) VALUES
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c2', 'BLOCK_ALLERGEN', NULL, 'PEANUT', NULL, 'Adam has a peanut allergy. Always check the pack label.', 'No peanuts for Adam', 'ACTIVE', 'SEED', '00000000-0000-0000-0000-0000000000a1', '00000000-0000-0000-0000-0000000000a1', now()),
 ('00000000-0000-0000-0000-00000000f001', NULL, 'BLOCK_CATEGORY', 'IN_GAME_PURCHASES', NULL, NULL, 'No in-game purchases', 'No in-game purchases', 'ACTIVE', 'SEED', '00000000-0000-0000-0000-0000000000a2', '00000000-0000-0000-0000-0000000000a2', now()),
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c2', 'BLOCK_CATEGORY', 'SUGARY_DRINKS', NULL, NULL, 'No fizzy drinks for Adam', 'No fizzy drinks for Adam', 'ACTIVE', 'SEED', '00000000-0000-0000-0000-0000000000a1', '00000000-0000-0000-0000-0000000000a1', now()),
 ('00000000-0000-0000-0000-00000000f001', NULL, 'APPROVAL_LIMIT', NULL, NULL, 5000, 'Anything over AED 50 needs a parent', 'Anything over AED 50 needs a parent', 'ACTIVE', 'SEED', '00000000-0000-0000-0000-0000000000a1', '00000000-0000-0000-0000-0000000000a1', now());

-- One request already waiting, so a judge who logs in as Omar or Sara has something to approve straight away
INSERT INTO spending_request (family_id, requester_id, kind, title, amount_minor, currency, category, status, agent_summary, created_at) VALUES
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c2', 'ASK_TO_BUY', 'Football for the park', 6500, 'AED', 'TOYS_AND_HOBBIES', 'PENDING',
  'Over the AED 50 family limit, so a parent decides. No family rule blocks it.', now() - interval '2 hours');

-- Demo wallets (DEMO MONEY) with an opening balance
INSERT INTO demo_wallet (id, family_id, member_id) VALUES
 ('00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c1'),
 ('00000000-0000-0000-0000-0000000000d2', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c2');

-- Weekly pocket money every Sunday for the last 11 weeks: Layla AED 100, Adam AED 60 (matches the budgets above).
-- "Today" is UAE time so it lines up with the core's clock.
INSERT INTO demo_wallet_entry (wallet_id, kind, amount_minor, description, created_at)
SELECT w.wallet_id, 'POCKET_MONEY', w.amount, 'Weekly pocket money (demo money)',
       (t.d - (extract(isodow FROM t.d)::int % 7) - 7 * k) + time '09:00'
FROM (SELECT (now() AT TIME ZONE 'Asia/Dubai')::date AS d) t
CROSS JOIN generate_series(0, 10) AS k
CROSS JOIN (VALUES ('00000000-0000-0000-0000-0000000000d1'::uuid, 10000),
                   ('00000000-0000-0000-0000-0000000000d2'::uuid, 6000)) AS w(wallet_id, amount);

INSERT INTO demo_wallet_entry (wallet_id, kind, amount_minor, description) VALUES
 ('00000000-0000-0000-0000-0000000000d1', 'PAYMENT', -1200, 'Bookshop (demo money)');

-- Goals: the emergency buffer first (Survival), then the summer trip (Good life), then the dream.
-- The kids' goals are their own and come out of their pocket money, not the family plan.
INSERT INTO goal (id, family_id, member_id, name, tier, target_minor, saved_minor, monthly_minor, target_date, priority) VALUES
 ('00000000-0000-0000-0000-0000000003f1', '00000000-0000-0000-0000-00000000f001', NULL, 'Emergency buffer', 'SURVIVAL',  2500000, 1000000, 500000, NULL,              10),
 ('00000000-0000-0000-0000-0000000003f2', '00000000-0000-0000-0000-00000000f001', NULL, 'Summer trip',      'GOOD_LIFE', 1200000,  360000, 150000, current_date + 248, 50),
 ('00000000-0000-0000-0000-0000000003f3', '00000000-0000-0000-0000-00000000f001', NULL, 'Home deposit',     'DREAM',    15000000,       0, NULL,   NULL,              90),
 ('00000000-0000-0000-0000-0000000003c1', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c1', 'Headphones',   'GOOD_LIFE', 30000, 12000, NULL, NULL, 100),
 ('00000000-0000-0000-0000-0000000003c2', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c2', 'Building set', 'GOOD_LIFE', 16000,  7200, NULL, NULL, 100);

INSERT INTO points_entry (family_id, member_id, points, reason) VALUES
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c1', 40, 'Finished lesson: needs vs wants'),
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c2', 25, 'Saved pocket money 2 weeks in a row');

-- A few parent payments, each tagged with what paid it. They happened before the cards' balances were typed in,
-- so the card balances already include them. The Visa statement demo file (documents/DemoSamples.java) has the
-- fuel and the dinner on it too: uploading it shows them as "already in your spending", not counted twice.
INSERT INTO ledger_transaction (family_id, member_id, occurred_on, description, merchant, category, direction, amount_minor,
                                duplicate_hash, source, paid_from_account_id) VALUES
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a1', current_date - 5, 'Weekly groceries', 'Carrefour',        'GROCERIES',  'DEBIT', 61250, encode(digest('seed-1', 'sha256'), 'hex'), 'SEED', '00000000-0000-0000-0000-0000000000e4'),
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a2', current_date - 3, 'Fuel',             'ENOC',             'TRANSPORT',  'DEBIT', 18000, encode(digest('seed-2', 'sha256'), 'hex'), 'SEED', '00000000-0000-0000-0000-0000000000e3'),
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a1', current_date - 2, 'Dinner out',       'Local restaurant', 'EATING_OUT', 'DEBIT', 23500, encode(digest('seed-3', 'sha256'), 'hex'), 'SEED', '00000000-0000-0000-0000-0000000000e3');

-- This month so far, following the day: the family's usual payments on their usual days of the month, up to today,
-- so the budgets look lived in from the 2nd of the month (nothing is dated today). The last 6 days are left to the Visa payments above (they
-- are on the demo statement), except early in the month. All paid from ENBD current by debit card.
-- The ENBD balance was typed after them (they are already in it), so the free money until pay day, the accounts and
-- the family wealth are the same on every day of the month. Each budget stays under its limit even on the 31st.
DROP TABLE IF EXISTS month_habits;
CREATE TEMP TABLE month_habits AS
SELECT v.*, d,
       d < current_date AND (d < current_date - 6 OR extract(day FROM current_date) <= 6) AS paid
FROM (VALUES
 ( 1, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',         'Carrefour',        'GROCERIES',  64000),
 ( 2, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Bread, milk and eggs',     'Spinneys',         'GROCERIES',   9500),
 ( 3, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Shawarma takeaway',        'Shawarma place',   'EATING_OUT',  9000),
 ( 4, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fuel',                     'ENOC',             'TRANSPORT',  18500),
 ( 6, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Family lunch',             'Al Mallah',        'EATING_OUT', 23500),
 (12, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Milk, bread and fruit',    'Spinneys',         'GROCERIES',  18000),
 (13, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Pizza night',              'Pizza delivery',   'EATING_OUT', 18000),
 (16, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',         'Carrefour',        'GROCERIES',  61000),
 (20, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Dinner with grandparents', 'Local restaurant', 'EATING_OUT', 42000),
 (23, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fuel',                     'ENOC',             'TRANSPORT',  19000)
) AS v(day, member, descr, merchant, cat, amt)
CROSS JOIN LATERAL (SELECT date_trunc('month', current_date)::date + v.day - 1 AS d) x;

INSERT INTO ledger_transaction (family_id, member_id, occurred_on, description, merchant, category, direction, amount_minor,
                                duplicate_hash, source, paid_from_account_id)
SELECT '00000000-0000-0000-0000-00000000f001', member, d, descr, merchant, cat, 'DEBIT', amt,
       encode(digest('seed-month-' || day || '-' || descr, 'sha256'), 'hex'), 'SEED', '00000000-0000-0000-0000-0000000000e1'
FROM month_habits WHERE paid;

DROP TABLE month_habits;

-- Two earlier months of a streaming subscription on the Visa, read from earlier statements. Nobody put it on the
-- commitments list. Uploading this month's Visa statement adds the third, and the Bookkeeper finds it.
INSERT INTO ledger_transaction (family_id, member_id, occurred_on, description, merchant, category, direction, amount_minor,
                                duplicate_hash, source, paid_from_account_id) VALUES
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a2', current_date - 71, 'SHAHID VIP', 'SHAHID VIP', 'ENTERTAINMENT', 'DEBIT', 3500, encode(digest('seed-4', 'sha256'), 'hex'), 'DOCUMENT', '00000000-0000-0000-0000-0000000000e3'),
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a2', current_date - 40, 'SHAHID VIP', 'SHAHID VIP', 'ENTERTAINMENT', 'DEBIT', 3500, encode(digest('seed-5', 'sha256'), 'hex'), 'DOCUMENT', '00000000-0000-0000-0000-0000000000e3');

-- Family outings (week 4), paid from the ENBD current account, so the Visa demo and the card warning are untouched.
-- With the two Shahid VIP payments above, the last 3 months average AED 1,520 against the AED 1,200 entertainment budget, and this month is already
-- AED 1,525. Uploading the demo Visa statement adds this month's Shahid VIP (AED 35), so after the upload it is exactly AED 1,560,
-- 130%, AED 360 over (the number the demo script says): the overspend alert and the "Outings" tip in Ways to save. Amounts differ every month on purpose,
-- so none of them looks like a subscription. This month's dates never fall before the 1st.
INSERT INTO ledger_transaction (family_id, member_id, occurred_on, description, merchant, category, direction, amount_minor,
                                duplicate_hash, source, paid_from_account_id)
SELECT '00000000-0000-0000-0000-00000000f001', v.member,
       CASE WHEN v.months_ago = 0 THEN greatest(date_trunc('month', current_date)::date, current_date - v.day)
            ELSE (date_trunc('month', current_date) - make_interval(months => v.months_ago))::date + v.day END,
       v.descr, v.merchant, 'ENTERTAINMENT', 'DEBIT', v.amt,
       encode(digest('seed-fun-' || v.months_ago || '-' || v.merchant || '-' || v.amt, 'sha256'), 'hex'), 'SEED',
       '00000000-0000-0000-0000-0000000000e1'
FROM (VALUES
 -- this month: day = days ago
 (0,  9, '00000000-0000-0000-0000-0000000000a1'::uuid, 'KidZania tickets',        'KidZania',           56000),
 (0,  6, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Theme park day',          'Dubai Parks',        64000),
 (0,  4, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Cinema, family of four',  'VOX Cinemas',        18500),
 (0,  1, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Bowling',                 'Bowling alley',      14000),
 -- last month and the two before: day = day of that month
 (1,  4, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Ski Dubai',               'Ski Dubai',          69000),
 (1, 11, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Cinema, family of four',  'VOX Cinemas',        22500),
 (1, 17, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Aquarium tickets',        'Dubai Aquarium',     38000),
 (1, 24, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Bowling',                 'Bowling alley',      18500),
 (2,  3, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Water park',              'Wild Wadi',          78000),
 (2, 10, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Cinema, family of four',  'VOX Cinemas',        24000),
 (2, 16, '00000000-0000-0000-0000-0000000000a1'::uuid, 'KidZania tickets',        'KidZania',           42000),
 (2, 23, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Escape room',             'Escape room',        18000),
 (3,  5, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Global Village',          'Global Village',     35000),
 (3, 12, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Cinema, family of four',  'VOX Cinemas',        19500),
 (3, 18, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Dubai Frame tickets',     'Dubai Frame',        31500),
 (3, 25, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Trampoline park',         'Trampoline park',    53000)
) AS v(months_ago, day, member, descr, merchant, amt);

-- ---------------------------------------------------------------- saving in gold (week 3)
-- Gold the family already holds (from the app mockups): 40 g of 24K for the home deposit and a 22K bangle for the
-- emergency buffer. Valued at today's sample price below: 40 g x AED 320 + 10 g x AED 296.50 = AED 15,765.
-- The bangle is worth less than was paid (making charges), so the screen shows the jewellery note.
INSERT INTO gold_holding (family_id, description, grams_mg, purity, paid_minor, bought_on, seller, bucket, goal_id,
                          is_jewellery, created_by) VALUES
 ('00000000-0000-0000-0000-00000000f001', 'Gold bar',            20000, '24K', 580000, current_date - 229, 'Gold Souk, Deira',     'GOALS', '00000000-0000-0000-0000-0000000003f3', FALSE, '00000000-0000-0000-0000-0000000000a2'),
 ('00000000-0000-0000-0000-00000000f001', 'Gold coins, 4 x 5 g', 20000, '24K', 620000, current_date - 115, 'Mall of the Emirates', 'GOALS', '00000000-0000-0000-0000-0000000003f3', FALSE, '00000000-0000-0000-0000-0000000000a1'),
 ('00000000-0000-0000-0000-00000000f001', 'Bangle',              10000, '22K', 340000, current_date - 40,  'Gold Souk, Deira',     'GOALS', '00000000-0000-0000-0000-0000000003f1', TRUE,  '00000000-0000-0000-0000-0000000000a1');

-- Today's price for the demo, so the "as of" time is always this morning. A sample, not a real rate.
INSERT INTO gold_price (family_id, purity, per_gram_minor, as_of, source, seeded) VALUES
 ('00000000-0000-0000-0000-00000000f001', '24K', 32000, least(now(), date_trunc('day', now() AT TIME ZONE 'Asia/Dubai') AT TIME ZONE 'Asia/Dubai' + interval '10 hours'), 'Sample Dubai retail rate (demo)', TRUE),
 ('00000000-0000-0000-0000-00000000f001', '22K', 29650, least(now(), date_trunc('day', now() AT TIME ZONE 'Asia/Dubai') AT TIME ZONE 'Asia/Dubai' + interval '10 hours'), 'Sample Dubai retail rate (demo)', TRUE),
 ('00000000-0000-0000-0000-00000000f001', '21K', 28300, least(now(), date_trunc('day', now() AT TIME ZONE 'Asia/Dubai') AT TIME ZONE 'Asia/Dubai' + interval '10 hours'), 'Sample Dubai retail rate (demo)', TRUE),
 ('00000000-0000-0000-0000-00000000f001', '18K', 24250, least(now(), date_trunc('day', now() AT TIME ZONE 'Asia/Dubai') AT TIME ZONE 'Asia/Dubai' + interval '10 hours'), 'Sample Dubai retail rate (demo)', TRUE);

-- ---------------------------------------------------------------- kids' logged spending (chat logging)
-- About 10 weeks of what Layla and Adam told the agent they bought, so "where did Layla's money go this month?"
-- has something to answer from on any day you reseed. Amounts in fils. Some school days are missing on purpose:
-- real kids forget to log, and the parent's answer should say so.
--
-- Layla (13): canteen Monday to Thursday, crisps on Friday, bubble tea every other Saturday, plus one-offs
-- Adam (9):   canteen Tue/Thu, ice cream on Saturday, cards or stickers every Sunday, one Robux card and
--             one cola (both against family rules)
WITH today AS (SELECT (now() AT TIME ZONE 'Asia/Dubai')::date AS d),
days AS (
    SELECT g AS ago, t.d - g AS d, extract(isodow FROM t.d - g)::int AS dow, (extract(week FROM t.d - g)::int % 2) AS odd_week
    FROM today t, generate_series(1, 74) AS g   -- nothing today, so the agent's nudge shows in the demo
),
habits AS (
    -- Layla
    SELECT '00000000-0000-0000-0000-0000000000c1'::uuid AS member, ago, d,
           (ARRAY['Chicken wrap', 'Pasta', 'Sandwich and juice'])[ago % 3 + 1] AS descr,
           'School canteen' AS merchant, 'SCHOOL_CANTEEN' AS cat, (ARRAY[800, 700, 900])[ago % 3 + 1] AS amt
    FROM days WHERE dow IN (1, 2, 3, 4) AND ago % 7 <> 3
    UNION ALL
    SELECT '00000000-0000-0000-0000-0000000000c1', ago, d, 'Crisps and water', 'School canteen', 'SNACKS', 400
    FROM days WHERE dow = 5 AND ago % 3 <> 0
    UNION ALL
    SELECT '00000000-0000-0000-0000-0000000000c1', ago, d, 'Bubble tea', 'Mall', 'EATING_OUT', 1600
    FROM days WHERE dow = 6 AND odd_week = 1
    -- Adam
    UNION ALL
    SELECT '00000000-0000-0000-0000-0000000000c2', ago, d, 'Juice and croissant', 'School canteen', 'SCHOOL_CANTEEN', 500
    FROM days WHERE dow IN (2, 4) AND ago % 4 <> 1
    UNION ALL
    SELECT '00000000-0000-0000-0000-0000000000c2', ago, d, 'Ice cream', 'Ice cream shop', 'SNACKS', 700
    FROM days WHERE dow = 6
    UNION ALL
    SELECT '00000000-0000-0000-0000-0000000000c2', ago, d,
           CASE WHEN odd_week = 1 THEN 'Pokemon cards' ELSE 'Football stickers' END, 'Toy shop', 'TOYS_AND_HOBBIES',
           CASE WHEN odd_week = 1 THEN 1500 ELSE 800 END
    FROM days WHERE dow = 7
),
one_offs AS (
    -- Adam's cola and Robux card stay in this month even in its first days, so the month's summary always has them
    -- (on the 1st that means today)
    SELECT v.member, v.ago,
           CASE WHEN v.cat IN ('SUGARY_DRINKS', 'IN_GAME_PURCHASES') THEN greatest(date_trunc('month', t.d)::date, t.d - v.ago)
                ELSE t.d - v.ago END AS d,
           v.descr, v.merchant, v.cat, v.amt
    FROM today t, (VALUES
     -- Layla
     ('00000000-0000-0000-0000-0000000000c1'::uuid,  2, 'Shawarma with friends',   'Shawarma place', 'EATING_OUT',              1200),
     ('00000000-0000-0000-0000-0000000000c1'::uuid,  5, 'Phone case',              'Mall kiosk',     'CLOTHES_AND_ACCESSORIES', 2500),
     ('00000000-0000-0000-0000-0000000000c1'::uuid, 12, 'Birthday gift for Mariam', NULL,            'GIFTS_AND_CHARITY',       2500),
     ('00000000-0000-0000-0000-0000000000c1'::uuid, 19, 'Notebook and gel pens',   'Bookshop',       'BOOKS_AND_STATIONERY',    1500),
     ('00000000-0000-0000-0000-0000000000c1'::uuid, 26, 'Popcorn at the cinema',   'Cinema',         'SNACKS',                  1800),
     ('00000000-0000-0000-0000-0000000000c1'::uuid, 33, 'Metro card top-up',       'Metro',          'TRANSPORT',               2000),
     ('00000000-0000-0000-0000-0000000000c1'::uuid, 40, 'Lip balm and hair clips', 'Pharmacy',       'CLOTHES_AND_ACCESSORIES', 2000),
     ('00000000-0000-0000-0000-0000000000c1'::uuid, 47, 'Shawarma with friends',   'Shawarma place', 'EATING_OUT',              1200),
     ('00000000-0000-0000-0000-0000000000c1'::uuid, 54, 'Gift for Teachers'' Day', NULL,             'GIFTS_AND_CHARITY',       2000),
     ('00000000-0000-0000-0000-0000000000c1'::uuid, 61, 'Sketchbook',              'Bookshop',       'BOOKS_AND_STATIONERY',    2200),
     ('00000000-0000-0000-0000-0000000000c1'::uuid, 68, 'Popcorn at the cinema',   'Cinema',         'SNACKS',                  1800),
     -- Adam
     ('00000000-0000-0000-0000-0000000000c2'::uuid,  3, 'Cola',                    'Supermarket',    'SUGARY_DRINKS',            300),
     ('00000000-0000-0000-0000-0000000000c2'::uuid,  6, 'Robux gift card',         'Supermarket',    'IN_GAME_PURCHASES',       2000),
     ('00000000-0000-0000-0000-0000000000c2'::uuid, 20, 'Slime kit',               'Toy shop',       'TOYS_AND_HOBBIES',        1200),
     ('00000000-0000-0000-0000-0000000000c2'::uuid, 34, 'Lego minifigure',         'Toy shop',       'TOYS_AND_HOBBIES',        1800),
     ('00000000-0000-0000-0000-0000000000c2'::uuid, 48, 'Charity box at school',   NULL,             'GIFTS_AND_CHARITY',        500),
     ('00000000-0000-0000-0000-0000000000c2'::uuid, 55, 'Slime kit',               'Toy shop',       'TOYS_AND_HOBBIES',        1200)
    ) AS v(member, ago, descr, merchant, cat, amt)
)
INSERT INTO ledger_transaction (family_id, member_id, occurred_on, description, merchant, category, direction,
                                amount_minor, duplicate_hash, source, logged_text)
SELECT '00000000-0000-0000-0000-00000000f001', x.member, x.d, x.descr, x.merchant, x.cat, 'DEBIT', x.amt,
       encode(digest('seed-kid-' || x.member || '-' || x.ago || '-' || x.descr, 'sha256'), 'hex'), 'SEED',
       (x.amt / 100) || ' dirhams ' || lower(x.descr)
FROM (SELECT * FROM habits UNION ALL SELECT * FROM one_offs) AS x;

-- What the kids logged came out of their demo wallets. Layla also moved AED 120 into her headphones goal
-- and Adam AED 72 into his building set (the saved amounts on their goals).
INSERT INTO demo_wallet_entry (wallet_id, kind, amount_minor, description)
SELECT w.id, 'PAYMENT', -SUM(t.amount_minor), 'Spending logged in chat (demo money)'
FROM demo_wallet w JOIN ledger_transaction t ON t.member_id = w.member_id AND t.source = 'SEED'
WHERE w.family_id = '00000000-0000-0000-0000-00000000f001'
GROUP BY w.id;
INSERT INTO demo_wallet_entry (wallet_id, kind, amount_minor, description) VALUES
 ('00000000-0000-0000-0000-0000000000d1', 'SAVINGS_MOVE', -12000, 'Into the headphones goal (demo money)'),
 ('00000000-0000-0000-0000-0000000000d2', 'SAVINGS_MOVE',  -7200, 'Into the building set goal (demo money)');

-- Home needs Sara and Omar planned last month and put off because the month's money didn't stretch.
-- Estimates are rough parent guesses; "Find the best price" replaces them with a shop's total.
INSERT INTO home_need (family_id, name, estimate_minor, planned_for, position, added_by) VALUES
 ('00000000-0000-0000-0000-00000000f001', 'Vacuum cleaner',                 45000, (date_trunc('month', current_date) - interval '1 month')::date, 1, '00000000-0000-0000-0000-0000000000a1'),
 ('00000000-0000-0000-0000-00000000f001', 'Bed sheets for the kids'' rooms', 18000, (date_trunc('month', current_date) - interval '1 month')::date, 2, '00000000-0000-0000-0000-0000000000a1'),
 ('00000000-0000-0000-0000-00000000f001', 'Water filter cartridges',        12000, (date_trunc('month', current_date) - interval '1 month')::date, 3, '00000000-0000-0000-0000-0000000000a2');


-- ---------------------------------------------------------------- a lived-in history (for the demo video)
-- Months of the family using the app before today, so every screen has something to show: budgets with a
-- "usual", last month's summary and statement full, bills marked paid, pay days said "it's in", the monthly move to
-- savings, charity in the Giving bucket, pocket money given from Cash at home, past requests, finished lessons and a
-- confirmed bucket split. All of it happened before the balances were typed in (created now, dated earlier), so
-- today's balances, the free money (AED 258), Entertainment (127% -> 130%) and Layla's headphones (jar AED 120 +
-- wallet AED 169) are unchanged. Nothing new is dated this calendar month except the bill payments, pay days and
-- moves below whose usual date falls in it; none of them is spending.

-- Everyday family payments in each of the last 6 months (day = day of that month): the 3 months below, and the same
-- habits 3 months earlier with slightly lower amounts, so every month's "usual" has 3 full months behind it. Under
-- every budget on average, so the only "Ways to save" tip stays the Outings one the demo script uses.
INSERT INTO ledger_transaction (family_id, member_id, occurred_on, description, merchant, category, direction, amount_minor,
                                duplicate_hash, source, paid_from_account_id)
SELECT '00000000-0000-0000-0000-00000000f001', v.member,
       (date_trunc('month', current_date) - make_interval(months => v.months_ago + s.shift))::date + v.day - 1,
       v.descr, v.merchant, v.cat, 'DEBIT',
       CASE WHEN s.shift = 0 OR v.cat = 'CHARITY' THEN v.amt ELSE round(v.amt * 0.95 / 500) * 500 END,
       encode(digest('seed-life-' || (v.months_ago + s.shift) || '-' || v.day || '-' || v.descr, 'sha256'), 'hex'), 'SEED', v.account
FROM (VALUES
 -- last month
 (1,  2, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Carrefour',            'GROCERIES',  64000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (1,  9, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Lulu Hypermarket',     'GROCERIES',  58500, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (1, 12, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Milk, bread and fruit',     'Spinneys',             'GROCERIES',  18000, '00000000-0000-0000-0000-0000000000e1'::uuid),
 (1, 16, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Carrefour',            'GROCERIES',  61000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (1, 23, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Lulu Hypermarket',     'GROCERIES',  55000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (1, 27, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Bakery and vegetables',     'Local market',         'GROCERIES',   8500, '00000000-0000-0000-0000-0000000000e5'::uuid),
 (1,  5, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fuel',                      'ENOC',                 'TRANSPORT',  18500, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (1, 14, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fuel',                      'ADNOC',                'TRANSPORT',  17500, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (1, 15, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Salik top-up',              'Salik',                'TRANSPORT',  10000, '00000000-0000-0000-0000-0000000000e1'::uuid),
 (1, 24, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fuel',                      'ENOC',                 'TRANSPORT',  19000, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (1,  6, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Family lunch',              'Al Mallah',            'EATING_OUT', 23500, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (1, 13, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Pizza night',               'Pizza delivery',       'EATING_OUT', 18000, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (1, 20, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Dinner with grandparents',  'Local restaurant',     'EATING_OUT', 42000, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (1, 26, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Breakfast out',             'Cafe',                 'EATING_OUT', 31000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (1, 10, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Cough syrup and vitamins',  'Pharmacy',             'HEALTH',      8500, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (1, 18, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Light bulbs and batteries', 'Hardware shop',        'HOME',        6500, '00000000-0000-0000-0000-0000000000e5'::uuid),
 (1, 21, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Winter jacket for Adam',    'Kids'' clothes shop',  'SHOPPING',   18000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (1,  3, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Monthly sadaqa',            'Emirates Red Crescent','CHARITY',    20000, '00000000-0000-0000-0000-0000000000e1'::uuid),
 -- two months ago
 (2,  3, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Carrefour',            'GROCERIES',  65500, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (2, 10, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Lulu Hypermarket',     'GROCERIES',  57000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (2, 17, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Carrefour',            'GROCERIES',  60000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (2, 24, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Lulu Hypermarket',     'GROCERIES',  61500, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (2, 26, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fruit and vegetables',      'Local market',         'GROCERIES',  12000, '00000000-0000-0000-0000-0000000000e5'::uuid),
 (2,  4, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fuel',                      'ENOC',                 'TRANSPORT',  18000, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (2, 13, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fuel',                      'ENOC',                 'TRANSPORT',  18500, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (2, 19, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Parking at the mall',       'Mall parking',         'TRANSPORT',   4000, '00000000-0000-0000-0000-0000000000e5'::uuid),
 (2, 23, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fuel',                      'ADNOC',                'TRANSPORT',  17000, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (2,  7, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Family lunch',              'Al Mallah',            'EATING_OUT', 27500, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (2, 14, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Dinner out',                'Local restaurant',     'EATING_OUT', 39000, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (2, 21, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Burgers after football',    'Burger place',         'EATING_OUT', 16000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (2, 25, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Pizza night',               'Pizza delivery',       'EATING_OUT', 24000, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (2, 11, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Kitchen pans',              'Home store',           'HOME',       22000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (2,  3, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Monthly sadaqa',            'Emirates Red Crescent','CHARITY',    20000, '00000000-0000-0000-0000-0000000000e1'::uuid),
 (2, 18, '00000000-0000-0000-0000-0000000000a1'::uuid, 'School charity drive',      'School',               'CHARITY',    10000, '00000000-0000-0000-0000-0000000000e5'::uuid),
 -- three months ago
 (3,  1, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Carrefour',            'GROCERIES',  62000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (3,  8, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Lulu Hypermarket',     'GROCERIES',  59000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (3, 11, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Milk, bread and fruit',     'Spinneys',             'GROCERIES',  14000, '00000000-0000-0000-0000-0000000000e1'::uuid),
 (3, 15, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Carrefour',            'GROCERIES',  64500, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (3, 22, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Weekly groceries',          'Lulu Hypermarket',     'GROCERIES',  56000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (3, 27, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Bakery and vegetables',     'Local market',         'GROCERIES',   9500, '00000000-0000-0000-0000-0000000000e5'::uuid),
 (3,  6, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fuel',                      'ENOC',                 'TRANSPORT',  17500, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (3, 15, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fuel',                      'ENOC',                 'TRANSPORT',  18000, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (3, 16, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Salik top-up',              'Salik',                'TRANSPORT',  10000, '00000000-0000-0000-0000-0000000000e1'::uuid),
 (3, 25, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Fuel',                      'ADNOC',                'TRANSPORT',  18500, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (3,  5, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Family lunch',              'Al Mallah',            'EATING_OUT', 21000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (3, 12, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Dinner out',                'Local restaurant',     'EATING_OUT', 45500, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (3, 19, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Breakfast out',             'Cafe',                 'EATING_OUT', 18500, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (3, 26, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Pizza night',               'Pizza delivery',       'EATING_OUT', 33000, '00000000-0000-0000-0000-0000000000e3'::uuid),
 (3,  9, '00000000-0000-0000-0000-0000000000a1'::uuid, 'School shoes, two pairs',   'Shoe shop',            'SHOPPING',   34000, '00000000-0000-0000-0000-0000000000e4'::uuid),
 (3, 20, '00000000-0000-0000-0000-0000000000a1'::uuid, 'Dentist, the part insurance didn''t pay', 'Dental clinic', 'HEALTH', 15000, '00000000-0000-0000-0000-0000000000e1'::uuid),
 (3,  3, '00000000-0000-0000-0000-0000000000a2'::uuid, 'Monthly sadaqa',            'Emirates Red Crescent','CHARITY',    20000, '00000000-0000-0000-0000-0000000000e1'::uuid)
) AS v(months_ago, day, member, descr, merchant, cat, amt, account)
CROSS JOIN (VALUES (0), (3)) AS s(shift);

-- The monthly move to savings, the day after Omar's pay: ENBD current -> ADCB savings, AED 5,000 (the emergency
-- buffer's monthly amount). A move between the family's own boxes, not spending.
INSERT INTO ledger_transaction (family_id, member_id, occurred_on, description, merchant, category, direction, amount_minor,
                                duplicate_hash, source, paid_from_account_id, transfer_to_account_id)
SELECT '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a2',
       (current_date + 21 - make_interval(months => k))::date, 'Moved to ADCB savings', NULL, 'TRANSFER', 'DEBIT', 500000,
       encode(digest('seed-move-' || k, 'sha256'), 'hex'), 'SEED',
       '00000000-0000-0000-0000-0000000000e1', '00000000-0000-0000-0000-0000000000e2'
FROM generate_series(1, 6) AS k;

-- Pay days a parent said "Yes, it's in": Omar's salary into ENBD, Sara's commission (the amounts above) into ADCB.
INSERT INTO income_arrival (income_id, pay_on, confirmed_by, confirmed_at, account_id, amount_minor)
SELECT '00000000-0000-0000-0000-0000000001a2', d, '00000000-0000-0000-0000-0000000000a2', d + time '09:30',
       '00000000-0000-0000-0000-0000000000e1', 2800000
FROM (SELECT (current_date + 20 - make_interval(months => k))::date AS d FROM generate_series(1, 6) AS k) x;
INSERT INTO income_arrival (income_id, pay_on, confirmed_by, confirmed_at, account_id, amount_minor)
SELECT income_id, received_on, '00000000-0000-0000-0000-0000000000a1', received_on + time '11:00',
       '00000000-0000-0000-0000-0000000000e2', amount_minor
FROM income_receipt WHERE income_id = '00000000-0000-0000-0000-0000000001a1';

-- Monthly bills marked paid on their last six due dates, from the box each one is paid from. DEWA was different each
-- month (it is an estimate, higher in summer).
INSERT INTO commitment_paid (commitment_id, due_on, amount_minor, account_id, paid_on, confirmed_by, confirmed_at)
SELECT c.id, x.d, CASE WHEN c.id = '00000000-0000-0000-0000-0000000002c4' THEN (ARRAY[86500, 93000, 112000, 128000, 141000, 136000])[x.k] ELSE c.amount_minor END,
       c.paid_from_account_id, x.d, '00000000-0000-0000-0000-0000000000a2', x.d + time '19:00'
FROM commitment c
CROSS JOIN LATERAL (SELECT k, (c.next_due_on - make_interval(months => k))::date AS d FROM generate_series(1, 6) AS k) x
WHERE c.family_id = '00000000-0000-0000-0000-00000000f001' AND c.frequency = 'MONTHLY';

-- Pocket money before this month came from Cash at home, given by Sara: each past Sunday's wallet top-up is linked
-- to her payment, as "Give pocket money" does. This month's top-ups stay as they were.
WITH given AS (
    SELECT e.id AS entry_id, gen_random_uuid() AS tx_id, (e.created_at AT TIME ZONE 'Asia/Dubai')::date AS d,
           e.amount_minor, w.member_id, m.display_name
    FROM demo_wallet_entry e JOIN demo_wallet w ON w.id = e.wallet_id JOIN member m ON m.id = w.member_id
    WHERE w.family_id = '00000000-0000-0000-0000-00000000f001' AND e.kind = 'POCKET_MONEY'
      AND (e.created_at AT TIME ZONE 'Asia/Dubai')::date < date_trunc('month', current_date)::date
), paid AS (
    INSERT INTO ledger_transaction (id, family_id, member_id, occurred_on, description, category, direction, amount_minor,
                                    duplicate_hash, source, paid_from_account_id)
    SELECT tx_id, '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000a1', d,
           'Pocket money for ' || display_name, 'POCKET_MONEY', 'DEBIT', amount_minor,
           encode(digest('seed-pocket-' || entry_id, 'sha256'), 'hex'), 'SEED', '00000000-0000-0000-0000-0000000000e5'
    FROM given
    RETURNING id
)
UPDATE demo_wallet_entry e SET ledger_transaction_id = g.tx_id, description = 'Pocket money from Sara'
FROM given g WHERE e.id = g.entry_id;

-- Requests the parents already decided, so the kids' and parents' lists have a history: Layla's art set (yes, paid
-- by a parent, nothing from her wallet), Adam's scooter (not now) and Adam's Robux card (blocked by the family rule).
INSERT INTO spending_request (id, family_id, requester_id, kind, title, amount_minor, currency, category, status, agent_summary, created_at, decided_at) VALUES
 ('00000000-0000-0000-0000-0000000004a1', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c1', 'ASK_TO_BUY', 'Art set for school', 7500, 'AED', 'BOOKS_AND_STATIONERY', 'APPROVED',
  'Over the AED 50 family limit, so a parent decides. No family rule blocks it.', now() - interval '24 days', now() - interval '24 days' + interval '3 hours'),
 ('00000000-0000-0000-0000-0000000004a2', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c2', 'ASK_TO_BUY', 'Electric scooter', 89900, 'AED', 'TOYS_AND_HOBBIES', 'REJECTED',
  'Over the AED 50 family limit, so a parent decides. It is more than 3 months of Adam''s pocket money.', now() - interval '17 days', now() - interval '16 days'),
 ('00000000-0000-0000-0000-0000000004a3', '00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c2', 'ASK_TO_BUY', 'Robux gift card', 5000, 'AED', 'IN_GAME_PURCHASES', 'BLOCKED',
  'Blocked by the family rule: No in-game purchases.', now() - interval '9 days', now() - interval '9 days');
INSERT INTO approval (request_id, approver_id, decision, note, decided_at) VALUES
 ('00000000-0000-0000-0000-0000000004a1', '00000000-0000-0000-0000-0000000000a1', 'APPROVED', 'Yes, it''s for school.', now() - interval '24 days' + interval '3 hours'),
 ('00000000-0000-0000-0000-0000000004a2', '00000000-0000-0000-0000-0000000000a2', 'REJECTED', 'Not now. Let''s save for it together for your birthday.', now() - interval '16 days');

-- Money lessons the kids already finished (Layla's stars above include "needs vs wants"); the rest are still to do.
INSERT INTO lesson_done (family_id, member_id, lesson_key, done_at) VALUES
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c1', 'needs-wants', now() - interval '20 days'),
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c1', 'small-spends', now() - interval '6 days'),
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c2', 'save-first', now() - interval '8 days');
INSERT INTO points_entry (family_id, member_id, points, reason) VALUES
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c1', 2, 'Money lesson: Small spends add up'),
 ('00000000-0000-0000-0000-00000000f001', '00000000-0000-0000-0000-0000000000c2', 2, 'Money lesson: Save first, then spend');

-- The money buckets Sara confirmed (the accountant's split for this family's income and bills).
INSERT INTO bucket_plan (id, family_id, status, proposed_by, created_by, confirmed_by, created_at, confirmed_at) VALUES
 ('00000000-0000-0000-0000-0000000005b1', '00000000-0000-0000-0000-00000000f001', 'ACTIVE', 'ENGINE',
  '00000000-0000-0000-0000-0000000000a1', '00000000-0000-0000-0000-0000000000a1', now() - interval '60 days', now() - interval '60 days');
INSERT INTO bucket_plan_line (plan_id, kind, share_bp, reason) VALUES
 ('00000000-0000-0000-0000-0000000005b1', 'COMMITMENTS', 3986, 'Covers this month''s bills first'),
 ('00000000-0000-0000-0000-0000000005b1', 'EVERYDAY',    2144, 'Covers the budgets'),
 ('00000000-0000-0000-0000-0000000005b1', 'GOALS',       2420, 'Covers the goal saving, plus the money left after the rest, so the goals fill sooner'),
 ('00000000-0000-0000-0000-0000000005b1', 'INVEST_ASIDE', 300, 'A small amount kept apart for the long term'),
 ('00000000-0000-0000-0000-0000000005b1', 'FUN',         1000, 'Spare money to enjoy, on top of the budgets'),
 ('00000000-0000-0000-0000-0000000005b1', 'GIVING',       150, 'Optional. Turn it off any time');

RESET TIME ZONE;
