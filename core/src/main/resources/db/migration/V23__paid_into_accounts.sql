-- "Yes, it's in" can now add the pay to an account's running balance, like a cash book entry: account_id and
-- amount_minor are set when the parent picks the account it landed in (left empty: the typed balance already holds it).
ALTER TABLE income_arrival ADD COLUMN account_id UUID REFERENCES money_account (id) ON DELETE SET NULL;
ALTER TABLE income_arrival ADD COLUMN amount_minor BIGINT CHECK (amount_minor IS NULL OR amount_minor >= 0);

-- A parent marks a bill payment as paid (on the day, or early from last month's pay), so the plan doesn't take it
-- off again. With an account, the payment also comes off that account's running balance.
CREATE TABLE commitment_paid (
    commitment_id UUID        NOT NULL REFERENCES commitment (id) ON DELETE CASCADE,
    due_on        DATE        NOT NULL,
    amount_minor  BIGINT      NOT NULL CHECK (amount_minor >= 0),
    account_id    UUID        REFERENCES money_account (id) ON DELETE SET NULL,
    paid_on       DATE        NOT NULL,
    confirmed_by  UUID        REFERENCES member (id) ON DELETE SET NULL,
    confirmed_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (commitment_id, due_on)
);
