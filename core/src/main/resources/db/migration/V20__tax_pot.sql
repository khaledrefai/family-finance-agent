-- Tax pot: money kept aside from pay that tax hasn't been taken out of yet (freelance, commission, a sole trader).
-- Income is still entered as what lands in the account. A parent switches the pot on per income and picks the
-- share to keep; the app never suggests a rate. The money engine plans on the rest and counts the pot until it is paid.

-- tax_aside_pct: the share a parent chose (whole percent). NULL = tax is already taken out, or none is due.
-- tax_aside_since: pay from this day on counts towards the pot (the day it was switched on, or a date the parent chose).
ALTER TABLE income
    ADD COLUMN tax_aside_pct   SMALLINT CHECK (tax_aside_pct BETWEEN 1 AND 60),
    ADD COLUMN tax_aside_since DATE;
ALTER TABLE income ADD CONSTRAINT income_tax_aside_has_start CHECK ((tax_aside_pct IS NULL) = (tax_aside_since IS NULL));

-- One row per family that has used the pot.
-- kept_apart: the pot is moved to a savings account (not counted as spendable), so it isn't taken off the current
-- accounts again. own_due_on: a due date the parent typed, used instead of (or where there are no) country dates.
CREATE TABLE tax_settings (
    family_id   UUID        PRIMARY KEY REFERENCES family (id) ON DELETE CASCADE,
    kept_apart  BOOLEAN     NOT NULL DEFAULT FALSE,
    own_due_on  DATE,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Tax a parent says was paid. It comes out of the pot.
CREATE TABLE tax_payment (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id    UUID         NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    paid_on      DATE         NOT NULL,
    amount_minor BIGINT       NOT NULL CHECK (amount_minor > 0),
    note         VARCHAR(120),
    recorded_by  UUID         REFERENCES member (id) ON DELETE SET NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX tax_payment_family_idx ON tax_payment (family_id, paid_on);
