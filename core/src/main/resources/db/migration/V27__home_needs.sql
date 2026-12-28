-- Home needs: things the family planned to buy for the home (a vacuum cleaner, bed sheets) and put off because the
-- month's money didn't stretch. They wait here, in the parents' order, until the money engine says one fits before
-- the next pay day. A price search fills in the best price found; buying one records a HOME payment and links it,
-- so Undo can take the payment back and put the need back on the list.
CREATE TABLE home_need (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id       UUID NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    name            VARCHAR(120) NOT NULL,
    -- What the parent thinks it costs; optional once a price search found one
    estimate_minor  BIGINT CHECK (estimate_minor IS NULL OR estimate_minor > 0),
    -- The month it was first planned for (1st of the month), to say "waiting since November"
    planned_for     DATE NOT NULL,
    position        INT NOT NULL DEFAULT 0,
    status          VARCHAR(10) NOT NULL DEFAULT 'WAITING' CHECK (status IN ('WAITING', 'BOUGHT', 'REMOVED')),
    -- The best offer of the last price search (the shop's page is the parent's to open)
    best_minor      BIGINT CHECK (best_minor IS NULL OR best_minor > 0),
    best_store      VARCHAR(120),
    best_title      VARCHAR(300),
    best_link       VARCHAR(2000),
    comparison_id   UUID,
    priced_at       TIMESTAMPTZ,
    added_by        UUID REFERENCES member (id) ON DELETE SET NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    bought_on       DATE,
    payment_id      UUID REFERENCES ledger_transaction (id) ON DELETE SET NULL
);
CREATE INDEX home_need_family_idx ON home_need (family_id, status, position);
