package ae.familyfinance.core.plan;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Marks the bill a recorded payment pays (see {@link BillMatch}), tied to that payment: the money already left the
 * account with the payment, so the mark takes nothing off a balance, and undoing the payment makes the bill due again.
 */
@Component
public class BillPayments {

    private final JdbcClient db;
    private final MoneyFacts facts;

    public BillPayments(JdbcClient db, MoneyFacts facts) {
        this.db = db;
        this.facts = facts;
    }

    /** The bill payment marked paid by this payment, or null when it doesn't clearly pay a bill. */
    public BillMatch.Match markFrom(UUID family, UUID member, UUID ledgerTx, LocalDate paidOn, long amountMinor,
                                    String description, String merchant) {
        MoneyFacts.Snapshot s = facts.load(family);
        BillMatch.Match m = BillMatch.find(s.commitments(), s.engine().billsPaid(), paidOn, amountMinor, description, merchant);
        if (m == null) {
            return null;
        }
        db.sql("""
                INSERT INTO commitment_paid (commitment_id, due_on, amount_minor, account_id, paid_on, confirmed_by,
                                             ledger_transaction_id)
                VALUES (?, ?, ?, NULL, ?, ?, ?)
                ON CONFLICT (commitment_id, due_on) DO NOTHING
                """).params(m.commitmentId(), m.dueOn(), amountMinor, paidOn, member, ledgerTx).update();
        return m;
    }
}
