-- Kids save for a silver coin (khaled 2026-12-31: "encourage kids to save by buying silver ounce").
-- A kid moves demo money from their wallet into their silver jar. When the jar is full, a parent buys a 1-ounce coin
-- outside the app and records it: the coin is the kid's, valued at today's price per ounce. Saving, not investing:
-- the app never says silver will go up, or when to buy.

-- Price of one troy ounce of fine silver. A family's own (typed in from the shop) before the shared sample.
CREATE TABLE silver_price (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id        UUID         REFERENCES family (id) ON DELETE CASCADE,       -- NULL = shared
    per_ounce_minor  BIGINT       NOT NULL CHECK (per_ounce_minor > 0),
    currency         CHAR(3)      NOT NULL DEFAULT 'AED',
    as_of            TIMESTAMPTZ  NOT NULL,
    source           VARCHAR(120) NOT NULL,
    seeded           BOOLEAN      NOT NULL DEFAULT FALSE
);
CREATE INDEX silver_price_latest_idx ON silver_price (family_id, as_of DESC);

-- The fallback, so silver always has a price with no feed and no typed price. Spot price for fine silver on
-- 31 Dec 2026 (goldpricez.com, AED 155.25 an ounce). Shops sell coins for a little more.
INSERT INTO silver_price (family_id, per_ounce_minor, currency, as_of, source, seeded) VALUES
 (NULL, 15525, 'AED', TIMESTAMPTZ '2026-12-31 12:00:00+04', 'Sample price from 31 Dec 2026, not a live rate', TRUE);

-- One open jar per kid at a time. Its money left the kid's wallet (a SAVINGS_MOVE entry).
CREATE TABLE silver_jar (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id    UUID         NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    member_id    UUID         NOT NULL REFERENCES member (id) ON DELETE CASCADE,
    saved_minor  BIGINT       NOT NULL DEFAULT 0 CHECK (saved_minor >= 0),
    currency     CHAR(3)      NOT NULL DEFAULT 'AED',
    status       VARCHAR(8)   NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'BOUGHT')),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    bought_at    TIMESTAMPTZ
);
CREATE UNIQUE INDEX silver_jar_one_open_idx ON silver_jar (member_id) WHERE status = 'OPEN';

-- A coin a parent bought for a kid with the kid's jar.
CREATE TABLE silver_coin (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id    UUID         NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    member_id    UUID         NOT NULL REFERENCES member (id) ON DELETE CASCADE,
    jar_id       UUID         REFERENCES silver_jar (id) ON DELETE SET NULL,
    ounces       INT          NOT NULL DEFAULT 1 CHECK (ounces > 0),
    paid_minor   BIGINT       NOT NULL CHECK (paid_minor > 0),
    from_jar_minor BIGINT     NOT NULL DEFAULT 0 CHECK (from_jar_minor >= 0),
    currency     CHAR(3)      NOT NULL DEFAULT 'AED',
    bought_on    DATE         NOT NULL,
    bought_by    UUID         REFERENCES member (id) ON DELETE SET NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX silver_coin_member_idx ON silver_coin (member_id);
