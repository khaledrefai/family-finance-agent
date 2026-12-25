-- Answers from people who only tried the demo family (no account), sent from the public page /feedback.
-- Same seven questions as parent_interview, plus an optional contact for a follow-up chat. Counted apart from real
-- families in the results ("tried the demo"). ip_hash: a salted hash of the sender's address, only to limit repeats.
CREATE TABLE demo_tester_answer (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    track_today       VARCHAR(20)  NOT NULL CHECK (track_today IN
                          ('BANK_APP', 'SPREADSHEET', 'OTHER_APP', 'NOTEBOOK', 'IN_MY_HEAD', 'NOT_REALLY')),
    hardest_part      VARCHAR(500),
    most_useful       VARCHAR(20)  NOT NULL CHECK (most_useful IN
                          ('KIDS_ASK', 'FREE_UNTIL_PAYDAY', 'RECEIPTS', 'PRICE_COMPARE', 'DINNERS', 'SUMMARY',
                           'GOALS', 'NOTHING_YET')),
    would_pay         VARCHAR(5)   NOT NULL CHECK (would_pay IN ('YES', 'MAYBE', 'NO')),
    max_monthly_aed   SMALLINT     NOT NULL CHECK (max_monthly_aed IN (0, 9, 19, 29, 49)),
    worth_paying_for  VARCHAR(500),
    recommend         SMALLINT     NOT NULL CHECK (recommend BETWEEN 0 AND 10),
    follow_up_ok      BOOLEAN      NOT NULL DEFAULT FALSE,
    name              VARCHAR(80),
    contact           VARCHAR(160),                -- only kept when follow_up_ok
    ip_hash           CHAR(64)     NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX demo_tester_answer_ip_idx ON demo_tester_answer (ip_hash, created_at DESC);
CREATE INDEX demo_tester_answer_created_idx ON demo_tester_answer (created_at DESC);
