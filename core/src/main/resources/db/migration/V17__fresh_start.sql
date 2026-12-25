-- "Start over": a parent types what is really in the accounts and cash now, and the money engine makes a fresh
-- plan until pay day. Spending the app can't place is saved as a payment in category UNPLACED ("Not sure where"),
-- which has no budget. Only one fresh plan is open per family; starting over again ends the one before.
CREATE TABLE fresh_start (
    id               UUID PRIMARY KEY,
    family_id        UUID        NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    started_on       DATE        NOT NULL,
    until_on         DATE        NOT NULL,             -- the day before pay day
    currency         CHAR(3)     NOT NULL,
    money_now_minor  BIGINT      NOT NULL,
    unplaced_minor   BIGINT      NOT NULL DEFAULT 0 CHECK (unplaced_minor >= 0),
    must_pay_minor   BIGINT      NOT NULL CHECK (must_pay_minor >= 0),
    left_minor       BIGINT      NOT NULL,             -- money now - must pay; below zero when short
    created_by       UUID        REFERENCES member (id) ON DELETE SET NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    ended_at         TIMESTAMPTZ,
    CHECK (until_on >= started_on)
);
CREATE UNIQUE INDEX fresh_start_one_open_idx ON fresh_start (family_id) WHERE ended_at IS NULL;

CREATE TABLE fresh_start_line (
    fresh_start_id   UUID        NOT NULL REFERENCES fresh_start (id) ON DELETE CASCADE,
    category         VARCHAR(40) NOT NULL,
    label            VARCHAR(80) NOT NULL,
    essential        BOOLEAN     NOT NULL,
    amount_minor     BIGINT      NOT NULL CHECK (amount_minor >= 0),
    position         INT         NOT NULL,
    PRIMARY KEY (fresh_start_id, category)
);
