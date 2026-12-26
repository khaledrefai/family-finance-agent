-- Each time a parent types a box's balance again (on Accounts, by starting over, or from a statement's closing balance),
-- what they typed and what the app had worked out just before. The money statement shows the difference honestly:
-- money that went (or came) without any payment saved for it. app_minor is NULL when the app had nothing to compare
-- (a card, or a box being opened).
CREATE TABLE balance_check (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id    UUID        NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    account_id   UUID        NOT NULL REFERENCES money_account (id) ON DELETE CASCADE,
    as_of        DATE        NOT NULL,
    typed_minor  BIGINT      NOT NULL,
    app_minor    BIGINT,
    how          VARCHAR(12) NOT NULL CHECK (how IN ('OPENED', 'TYPED', 'START_OVER', 'STATEMENT')),
    typed_by     UUID        REFERENCES member (id) ON DELETE SET NULL,
    -- now() of the same transaction that set money_account.balance_typed_at, so the two are equal
    typed_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX balance_check_account_idx ON balance_check (account_id, typed_at);
