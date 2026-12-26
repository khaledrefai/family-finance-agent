-- A payment a parent records (Add spending, Chat, a statement) that pays a bill marks that bill payment as paid, so
-- the plan doesn't take it off again. The mark goes with the payment: undo the payment and the bill is due again.
ALTER TABLE commitment_paid ADD COLUMN ledger_transaction_id UUID REFERENCES ledger_transaction (id) ON DELETE CASCADE;
