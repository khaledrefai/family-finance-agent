-- Demo orders: "Buy it for me" for a home need or this week's groceries. The app places a pretend order at the shop
-- it found (no shop is contacted, no money moves) and records the family's payment for it, so the budgets, the
-- statement and the home needs list change as if it were bought. Cancel takes the payment back. Real orders need the
-- shops' partner agreements (after the championship).
CREATE TABLE demo_order (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id     UUID NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    kind          VARCHAR(12) NOT NULL CHECK (kind IN ('HOME_NEED', 'GROCERIES')),
    order_ref     VARCHAR(20) NOT NULL,
    store         VARCHAR(120) NOT NULL,
    -- [{name, store, title, packs, cost (fils), link}]
    items         JSONB NOT NULL,
    total_minor   BIGINT NOT NULL CHECK (total_minor > 0),
    currency      VARCHAR(3) NOT NULL,
    status        VARCHAR(10) NOT NULL DEFAULT 'PLACED' CHECK (status IN ('PLACED', 'CANCELLED')),
    arrives_on    DATE NOT NULL,
    home_need_id  UUID REFERENCES home_need (id) ON DELETE SET NULL,
    payment_id    UUID REFERENCES ledger_transaction (id) ON DELETE SET NULL,
    paid_from     VARCHAR(120),
    placed_by     UUID REFERENCES member (id) ON DELETE SET NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX demo_order_family_idx ON demo_order (family_id, created_at DESC);
