-- Pocket money a parent gives: one payment out of the parent's account (ledger_transaction, category POCKET_MONEY)
-- and one entry into the child's demo wallet, linked so Undo takes back both and a change of amount changes both.
-- The child's own spending is theirs (member role CHILD), never counted in the family's budgets, so the money is
-- counted once: when it leaves the parent's account.
ALTER TABLE demo_wallet_entry
    ADD COLUMN ledger_transaction_id UUID REFERENCES ledger_transaction (id) ON DELETE CASCADE;
CREATE UNIQUE INDEX demo_wallet_entry_ledger_tx_idx ON demo_wallet_entry (ledger_transaction_id)
    WHERE ledger_transaction_id IS NOT NULL;
