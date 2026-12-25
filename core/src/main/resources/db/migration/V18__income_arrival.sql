-- A parent's "yes, it's in": this pay day's money has reached the account, so the typed balance already holds it.
-- Until then (or until the balance is typed again on a later day), "free until pay day" still adds that pay.
CREATE TABLE income_arrival (
    income_id    UUID         NOT NULL REFERENCES income (id) ON DELETE CASCADE,
    pay_on       DATE         NOT NULL,
    confirmed_by UUID         REFERENCES member (id) ON DELETE SET NULL,
    confirmed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (income_id, pay_on)
);
