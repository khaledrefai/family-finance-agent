-- Each bank account and cash box keeps a running balance, like an accountant's cash book: the balance a parent
-- typed, less what was paid from it and plus what was moved into it since. balance_typed_at is when that balance
-- was typed, so a payment recorded before it (already in the balance) is never taken off twice. Accounts that
-- already exist start counting from now, so nothing they show changes until the next payment.
ALTER TABLE money_account ADD COLUMN balance_typed_at TIMESTAMPTZ NOT NULL DEFAULT now();

-- Running balances add up what was paid from (or moved into) one account since its balance was typed
CREATE INDEX IF NOT EXISTS ledger_paid_from_idx ON ledger_transaction (paid_from_account_id) WHERE paid_from_account_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ledger_transfer_to_idx ON ledger_transaction (transfer_to_account_id) WHERE transfer_to_account_id IS NOT NULL;
