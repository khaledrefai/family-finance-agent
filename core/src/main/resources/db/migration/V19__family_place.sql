-- A family can change its country and currency (2026-12-26). The family row already has both columns:
-- family.country (ISO 3166 alpha-2, default 'AE', from V3) and family.currency (ISO 4217, default 'AED', from V1).
--
-- family_place_change keeps each change, so the app can say plainly what happened to the saved amounts:
--   CONVERTED     every saved amount was multiplied once by the rate the parent typed (1 old = rate new)
--   SAME_NUMBERS  the parent said the numbers were already in the new currency; only the label changed
--   NONE          only the country changed; the currency and the amounts stayed as they were
CREATE TABLE family_place_change (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id      UUID          NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    member_id      UUID          REFERENCES member (id) ON DELETE SET NULL,
    from_country   CHAR(2)       NOT NULL,
    to_country     CHAR(2)       NOT NULL,
    from_currency  CHAR(3)       NOT NULL,
    to_currency    CHAR(3)       NOT NULL,
    how            VARCHAR(12)   NOT NULL CHECK (how IN ('CONVERTED', 'SAME_NUMBERS', 'NONE')),
    rate           NUMERIC(18, 8) CHECK (rate > 0),
    changed_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT converted_has_rate CHECK ((how = 'CONVERTED') = (rate IS NOT NULL))
);
CREATE INDEX family_place_change_family_idx ON family_place_change (family_id, changed_at DESC);
