package ae.familyfinance.core.statement;

import ae.familyfinance.core.plan.MoneyFacts;
import ae.familyfinance.core.plan.MoneyFacts.AccountFact;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Keeps a line each time a box's balance is typed again: what the parent typed and what the app had worked out just
 * before. The money statement shows the gap as money that went or came without a payment saved for it.
 * Call {@link #appBalances} before the balance is changed, and {@link #record} in the same transaction as the UPDATE.
 */
@Component
public class BalanceChecks {

    public enum How { OPENED, TYPED, START_OVER, STATEMENT }

    private final JdbcClient db;
    private final MoneyFacts facts;

    public BalanceChecks(JdbcClient db, MoneyFacts facts) {
        this.db = db;
        this.facts = facts;
    }

    /** Each bank account's and cash box's running balance as the app has it now (cards are left out). */
    public Map<UUID, Long> appBalances(UUID family) {
        Map<UUID, Long> out = new HashMap<>();
        for (AccountFact a : facts.load(family).accounts()) {
            if (!a.isCard()) {
                out.put(a.id(), a.balanceMinor());
            }
        }
        return out;
    }

    /** {@code appMinor}: what the app had for the box just before, or null (a card, or a box being opened). */
    public void record(UUID family, UUID account, long typedMinor, Long appMinor, LocalDate asOf, UUID member, How how) {
        db.sql("""
                INSERT INTO balance_check (family_id, account_id, as_of, typed_minor, app_minor, how, typed_by)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """).params(family, account, asOf, typedMinor, appMinor, how.name(), member).update();
    }
}
