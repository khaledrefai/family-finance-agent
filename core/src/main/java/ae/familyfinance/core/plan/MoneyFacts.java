package ae.familyfinance.core.plan;

import ae.familyfinance.core.accounts.CardBillEngine;
import ae.familyfinance.core.accounts.CardBillEngine.Bill;
import ae.familyfinance.core.accounts.CardBillEngine.Card;
import ae.familyfinance.core.accounts.CardBillEngine.CardLine;
import ae.familyfinance.core.plan.CashflowEngine.BudgetFact;
import ae.familyfinance.core.plan.CashflowEngine.CardDue;
import ae.familyfinance.core.plan.CashflowEngine.CommitmentFact;
import ae.familyfinance.core.plan.CashflowEngine.Dated;
import ae.familyfinance.core.plan.CashflowEngine.Facts;
import ae.familyfinance.core.plan.CashflowEngine.GoalFact;
import ae.familyfinance.core.plan.CashflowEngine.IncomeFact;
import ae.familyfinance.core.tax.TaxEngine;
import ae.familyfinance.core.tax.TaxEngine.TaxedIncome;
import ae.familyfinance.core.tax.TaxRules;
import ae.familyfinance.core.money.Money;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Loads everything the money engine needs for one family, in one place, and builds the engines from it.
 * Only ACTIVE records count: drafts an agent filled in are ignored until a parent confirms them.
 *
 * <p>An income with a tax share ({@code income.tax_aside_pct}) is handed to the engines as what is left once the
 * share is kept, so every plan, bucket and budget check uses that. The pot itself is worked out here too: the part
 * already in the typed balances is taken off what is free now, unless the family moves it to a savings account.
 */
@Component
public class MoneyFacts {

    /**
     * An account or card as the family typed it. For a bank account or cash, {@code balanceMinor} is the running
     * balance, like a cash book: the balance typed on {@code asOf} ({@code typedMinor}), less what was paid from it
     * and plus what was moved into it since. For a card both are what was owed when it was typed (the card's bill
     * engine adds its own purchases).
     */
    public record AccountFact(UUID id, UUID ownerId, String ownerName, String kind, String label, String last4,
                              long balanceMinor, LocalDate asOf, boolean savings, Long limitMinor,
                              Integer statementDay, Integer dueDay, long typedMinor) {

        public AccountFact(UUID id, UUID ownerId, String ownerName, String kind, String label, String last4,
                           long balanceMinor, LocalDate asOf, boolean savings, Long limitMinor,
                           Integer statementDay, Integer dueDay) {
            this(id, ownerId, ownerName, kind, label, last4, balanceMinor, asOf, savings, limitMinor, statementDay,
                    dueDay, balanceMinor);
        }

        public boolean isCard() {
            return "CREDIT_CARD".equals(kind);
        }

        /** Money that can be used day to day: current accounts and cash, not savings and not cards. */
        public boolean isSpendable() {
            return "CASH".equals(kind) || ("BANK".equals(kind) && !savings);
        }
    }

    /** The family's tax pot: its settings and the pot worked out from them. {@code pot} is null when no income has a share. */
    public record Tax(String country, TaxRules.Rule rule, boolean keptApart, LocalDate ownDueOn,
                      List<TaxedIncome> incomes, TaxEngine.Pot pot) {

        public boolean active() {
            return pot != null;
        }
    }

    /**
     * One family's money facts at one moment, plus the engines built from them. {@code incomes} are as the plan uses
     * them: after any tax share is kept.
     */
    public record Snapshot(UUID familyId, LocalDate today, String currency, List<IncomeFact> incomes,
                           List<CommitmentFact> commitments, List<BudgetFact> budgets, List<GoalFact> goals,
                           List<AccountFact> accounts, Map<UUID, List<CardLine>> cardLines,
                           Map<UUID, Bill> bills, CashflowEngine engine, Tax tax) {

        public Card card(AccountFact a) {
            return MoneyFacts.card(a, currency);
        }
    }

    private final JdbcClient db;
    private final Clock clock;

    public MoneyFacts(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    public Snapshot load(UUID family) {
        LocalDate today = LocalDate.now(clock);
        String[] place = db.sql("SELECT currency, country FROM family WHERE id = ?").param(family)
                .query((rs, n) -> new String[]{rs.getString(1), rs.getString(2)}).single();
        String currency = place[0];

        List<TaxedIncome> taxed = new ArrayList<>();
        List<IncomeFact> incomes = incomes(family, taxed);
        List<CommitmentFact> commitments = commitments(family);
        List<BudgetFact> budgets = budgets(family);
        List<GoalFact> goals = familyGoals(family);
        List<AccountFact> accounts = accounts(family);
        Map<UUID, List<CardLine>> cardLines = cardLines(family);

        Map<UUID, Bill> bills = new LinkedHashMap<>();
        List<CardDue> dues = new ArrayList<>();
        long spendable = 0;
        LocalDate balancesAsOf = null;
        for (AccountFact a : accounts) {
            if (a.isCard()) {
                List<CardLine> lines = cardLines.getOrDefault(a.id(), List.of());
                Bill closed = CardBillEngine.closedUnpaid(card(a, currency), lines, today);
                Bill next = CardBillEngine.forecast(card(a, currency), lines, today);
                bills.put(a.id(), closed == null ? next : closed);
                if (closed != null) {
                    dues.add(new CardDue(a.id(), a.label(), closed.dueOn(), closed.bill().minor()));
                }
                dues.add(new CardDue(a.id(), a.label(), next.dueOn(), next.bill().minor()));
            } else if (a.isSpendable()) {
                spendable = Math.addExact(spendable, a.balanceMinor());
                if (balancesAsOf == null || a.asOf().isAfter(balancesAsOf)) {
                    balancesAsOf = a.asOf();
                }
            }
        }
        java.util.Set<CashflowEngine.Arrived> arrived = arrived(family, today);
        java.util.Set<CashflowEngine.Paid> paid = billsPaid(family, today);
        String typedBeforePay = typedBeforePay(family, today);
        Facts facts = new Facts(today, currency, incomes, commitments, budgets, goals, spendable, dues, balancesAsOf, arrived,
                0, paid, typedBeforePay);
        CashflowEngine engine = new CashflowEngine(facts);
        Tax tax = tax(family, place[1], taxed, engine, today, currency);
        if (tax.active() && !tax.keptApart() && tax.pot().heldInAccounts().isPositive()) {
            engine = new CashflowEngine(new Facts(today, currency, incomes, commitments, budgets, goals, spendable, dues,
                    balancesAsOf, arrived, tax.pot().heldInAccounts().minor(), paid, typedBeforePay));
        }
        return new Snapshot(family, today, currency, incomes, commitments, budgets, goals, accounts, cardLines, bills,
                engine, tax);
    }

    /** The tax pot. Pay the engine still counts as arriving isn't in the balance yet, so its share isn't held there. */
    private Tax tax(UUID family, String country, List<TaxedIncome> taxed, CashflowEngine engine, LocalDate today, String currency) {
        TaxRules.Rule rule = TaxRules.forCountry(country);
        record Settings(boolean keptApart, LocalDate ownDueOn) {
        }
        Settings settings = db.sql("SELECT kept_apart, own_due_on FROM tax_settings WHERE family_id = ?").param(family)
                .query((rs, n) -> new Settings(rs.getBoolean(1), rs.getObject(2, LocalDate.class))).optional()
                .orElse(new Settings(false, null));
        if (taxed.isEmpty()) {
            return new Tax(country, rule, settings.keptApart(), settings.ownDueOn(), List.of(), null);
        }
        java.util.Set<CashflowEngine.Arrived> pending = new java.util.HashSet<>();
        engine.payPending().forEach(p -> pending.add(new CashflowEngine.Arrived(p.incomeId(), p.on())));
        List<Dated> payments = db.sql("SELECT paid_on, amount_minor FROM tax_payment WHERE family_id = ? ORDER BY paid_on")
                .param(family).query((rs, n) -> new Dated(rs.getObject(1, LocalDate.class), rs.getLong(2), null)).list();
        LocalDate own = settings.ownDueOn() != null && !settings.ownDueOn().isBefore(today) ? settings.ownDueOn() : null;
        LocalDate due = own != null ? own : TaxRules.nextDue(rule, today);
        TaxEngine.Pot pot = TaxEngine.pot(taxed, payments, pending, today, currency, due);
        return new Tax(country, rule, settings.keptApart(), settings.ownDueOn(), List.copyOf(taxed), pot);
    }

    static Card card(AccountFact a, String currency) {
        return new Card(a.id(), a.label(), a.balanceMinor(), a.asOf(), a.limitMinor(), a.statementDay(), a.dueDay(), currency);
    }

    // ------------------------------------------------------------------ queries

    /** Pay days a parent said have reached the account, from the last two months (older ones no longer matter). */
    private java.util.Set<CashflowEngine.Arrived> arrived(UUID family, LocalDate today) {
        return new java.util.HashSet<>(db.sql("""
                SELECT a.income_id, a.pay_on FROM income_arrival a JOIN income i ON i.id = a.income_id
                WHERE i.family_id = ? AND a.pay_on >= ?
                """).params(family, today.minusMonths(2))
                .query((rs, n) -> new CashflowEngine.Arrived(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class)))
                .list());
    }

    /** Bill payments a parent marked as paid, from the last two months on (older ones no longer matter). */
    private java.util.Set<CashflowEngine.Paid> billsPaid(UUID family, LocalDate today) {
        return new java.util.HashSet<>(db.sql("""
                SELECT p.commitment_id, p.due_on FROM commitment_paid p JOIN commitment c ON c.id = p.commitment_id
                WHERE c.family_id = ? AND p.due_on >= ?
                """).params(family, today.minusMonths(2))
                .query((rs, n) -> new CashflowEngine.Paid(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class)))
                .list());
    }

    /**
     * A pay a parent said is in (without picking an account) after every current account and cash balance was last
     * typed: those balances can't hold it, so Today asks for today's balance. Null when there is none.
     */
    private String typedBeforePay(UUID family, LocalDate today) {
        return db.sql("""
                SELECT i.name FROM income_arrival a JOIN income i ON i.id = a.income_id
                WHERE i.family_id = ? AND a.account_id IS NULL AND a.pay_on >= ?
                  AND a.confirmed_at > (SELECT max(m.balance_typed_at) FROM money_account m
                                        WHERE m.family_id = ? AND m.status = 'ACTIVE'
                                          AND (m.kind = 'CASH' OR (m.kind = 'BANK' AND NOT m.is_savings)))
                ORDER BY a.confirmed_at DESC LIMIT 1
                """).params(family, today.minusDays(35), family).query(String.class).optional().orElse(null);
    }

    /** Incomes as the plan uses them (after any tax share); those with a share are also added to {@code taxed}, as typed. */
    private List<IncomeFact> incomes(UUID family, List<TaxedIncome> taxed) {
        Map<UUID, List<Dated>> receipts = new HashMap<>();
        db.sql("""
                SELECT r.income_id, r.received_on, r.amount_minor
                FROM income_receipt r JOIN income i ON i.id = r.income_id
                WHERE i.family_id = ? ORDER BY r.received_on
                """).param(family)
                .query((rs, n) -> {
                    receipts.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
                            .add(new Dated(rs.getObject(2, LocalDate.class), rs.getLong(3), null));
                    return null;
                }).list();
        return db.sql("""
                SELECT id, name, kind, amount_minor, frequency, next_on, base_override_minor, tax_aside_pct, tax_aside_since
                FROM income WHERE family_id = ? AND status = 'ACTIVE' ORDER BY amount_minor DESC, name
                """).param(family)
                .query((rs, n) -> {
                    UUID id = rs.getObject(1, UUID.class);
                    IncomeFact typed = new IncomeFact(id, rs.getString(2), IncomeKind.valueOf(rs.getString(3)), rs.getLong(4),
                            Frequency.valueOf(rs.getString(5)), rs.getObject(6, LocalDate.class),
                            rs.getObject(7, Long.class), receipts.getOrDefault(id, List.of()));
                    Integer pct = rs.getObject(8, Integer.class);
                    if (pct == null || pct <= 0) {
                        return typed;
                    }
                    taxed.add(new TaxedIncome(typed, pct, rs.getObject(9, LocalDate.class)));
                    return afterTax(typed, pct);
                }).list();
    }

    /** The income the plan counts once the tax share is kept: the amount, the careful month and each month paid. */
    static IncomeFact afterTax(IncomeFact i, int pct) {
        return new IncomeFact(i.id(), i.name(), i.kind(), net(i.amountMinor(), pct), i.frequency(), i.nextOn(),
                i.baseOverrideMinor() == null ? null : net(i.baseOverrideMinor(), pct),
                i.receipts().stream().map(r -> new Dated(r.on(), net(r.minor(), pct), r.label())).toList());
    }

    private static long net(long minor, int pct) {
        // The currency doesn't change the sum; only the minor units are kept
        return TaxEngine.afterTax(new Money(minor, Money.AED), pct).minor();
    }

    private List<CommitmentFact> commitments(UUID family) {
        Map<UUID, List<Dated>> dates = new HashMap<>();
        db.sql("""
                SELECT o.commitment_id, o.due_on, o.amount_minor, o.label
                FROM commitment_occurrence o JOIN commitment c ON c.id = o.commitment_id
                WHERE c.family_id = ? ORDER BY o.due_on
                """).param(family)
                .query((rs, n) -> {
                    dates.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
                            .add(new Dated(rs.getObject(2, LocalDate.class), rs.getLong(3), rs.getString(4)));
                    return null;
                }).list();
        return db.sql("""
                SELECT id, name, kind, amount_minor, frequency, next_due_on, remaining_count, summer_amount_minor,
                       reserved_minor, is_estimate
                FROM commitment WHERE family_id = ? AND status = 'ACTIVE' ORDER BY next_due_on, name
                """).param(family)
                .query((rs, n) -> {
                    UUID id = rs.getObject(1, UUID.class);
                    return new CommitmentFact(id, rs.getString(2), CommitmentKind.valueOf(rs.getString(3)), rs.getLong(4),
                            Frequency.valueOf(rs.getString(5)), rs.getObject(6, LocalDate.class),
                            rs.getObject(7, Integer.class), rs.getObject(8, Long.class), rs.getLong(9),
                            rs.getBoolean(10), dates.getOrDefault(id, List.of()));
                }).list();
    }

    private List<BudgetFact> budgets(UUID family) {
        return db.sql("""
                SELECT b.category, b.period, b.limit_minor, m.display_name
                FROM budget b LEFT JOIN member m ON m.id = b.member_id
                WHERE b.family_id = ? ORDER BY b.member_id NULLS FIRST, b.limit_minor DESC
                """).param(family)
                .query((rs, n) -> new BudgetFact(budgetLabel(rs.getString(1), rs.getString(4)),
                        "WEEKLY".equals(rs.getString(2)), rs.getLong(3)))
                .list();
    }

    private List<GoalFact> familyGoals(UUID family) {
        return db.sql("""
                SELECT id, name, tier, target_minor, saved_minor, monthly_minor, target_date, priority
                FROM goal WHERE family_id = ? AND member_id IS NULL AND status = 'ACTIVE'
                ORDER BY priority, created_at
                """).param(family)
                .query((rs, n) -> new GoalFact(rs.getObject(1, UUID.class), rs.getString(2),
                        Tier.valueOf(rs.getString(3)), rs.getLong(4), rs.getLong(5), rs.getObject(6, Long.class),
                        rs.getObject(7, LocalDate.class), rs.getInt(8)))
                .list();
    }

    private List<AccountFact> accounts(UUID family) {
        Map<UUID, Long> moved = movedSinceTyped(family);
        return db.sql("""
                SELECT a.id, a.owner_member_id, m.display_name, a.kind, a.label, a.last4, a.balance_minor,
                       a.balance_as_of, a.is_savings, a.limit_minor, a.statement_day, a.due_day
                FROM money_account a LEFT JOIN member m ON m.id = a.owner_member_id
                WHERE a.family_id = ? AND a.status = 'ACTIVE'
                ORDER BY CASE a.kind WHEN 'BANK' THEN 0 WHEN 'CREDIT_CARD' THEN 1 ELSE 2 END, a.created_at, a.label
                """).param(family)
                .query((rs, n) -> {
                    UUID id = rs.getObject(1, UUID.class);
                    long typed = rs.getLong(7);
                    return new AccountFact(id, rs.getObject(2, UUID.class),
                            rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                            Math.addExact(typed, moved.getOrDefault(id, 0L)),
                            rs.getObject(8, LocalDate.class), rs.getBoolean(9), rs.getObject(10, Long.class),
                            rs.getObject(11, Integer.class), rs.getObject(12, Integer.class), typed);
                })
                .list();
    }

    /**
     * For each bank account and cash box, what changed since its balance was typed: payments out of it (−),
     * refunds into it (+), money moved into it from another account (+), pay a parent said landed in it (+) and bills
     * a parent marked as paid from it (−). Only what was recorded after the
     * balance was typed and happened on or after its date counts: anything else is already in the typed balance.
     */
    private Map<UUID, Long> movedSinceTyped(UUID family) {
        Map<UUID, Long> out = new HashMap<>();
        db.sql("""
                SELECT a.id, COALESCE(sum(x.delta), 0)
                FROM money_account a
                JOIN (SELECT t.paid_from_account_id AS account_id, t.occurred_on, t.created_at,
                             CASE WHEN t.direction = 'DEBIT' THEN -t.amount_minor ELSE t.amount_minor END AS delta
                      FROM ledger_transaction t
                      WHERE t.family_id = ? AND t.duplicate_of_id IS NULL AND t.paid_from_account_id IS NOT NULL
                      UNION ALL
                      SELECT t.transfer_to_account_id, t.occurred_on, t.created_at, t.amount_minor
                      FROM ledger_transaction t
                      WHERE t.family_id = ? AND t.duplicate_of_id IS NULL AND t.transfer_to_account_id IS NOT NULL
                      UNION ALL
                      SELECT r.account_id, r.pay_on, r.confirmed_at, r.amount_minor
                      FROM income_arrival r JOIN income i ON i.id = r.income_id
                      WHERE i.family_id = ? AND r.account_id IS NOT NULL AND r.amount_minor IS NOT NULL
                      UNION ALL
                      SELECT p.account_id, p.paid_on, p.confirmed_at, -p.amount_minor
                      FROM commitment_paid p JOIN commitment c ON c.id = p.commitment_id
                      WHERE c.family_id = ? AND p.account_id IS NOT NULL) x
                  ON x.account_id = a.id
                WHERE a.family_id = ? AND a.kind <> 'CREDIT_CARD'
                  AND x.created_at > a.balance_typed_at AND x.occurred_on >= a.balance_as_of
                GROUP BY a.id
                """).params(family, family, family, family, family)
                .query((rs, n) -> out.put(rs.getObject(1, UUID.class), rs.getLong(2))).list();
        return out;
    }

    /** Purchases on a card (+), and refunds or payments into it (−). */
    private Map<UUID, List<CardLine>> cardLines(UUID family) {
        Map<UUID, List<CardLine>> out = new HashMap<>();
        db.sql("""
                SELECT t.paid_from_account_id, t.transfer_to_account_id, t.direction, t.occurred_on, t.amount_minor
                FROM ledger_transaction t
                WHERE t.family_id = ? AND t.duplicate_of_id IS NULL
                  AND (t.paid_from_account_id IN (SELECT id FROM money_account WHERE family_id = ? AND kind = 'CREDIT_CARD')
                    OR t.transfer_to_account_id IN (SELECT id FROM money_account WHERE family_id = ? AND kind = 'CREDIT_CARD'))
                """).params(family, family, family)
                .query((rs, n) -> {
                    UUID from = rs.getObject(1, UUID.class);
                    UUID to = rs.getObject(2, UUID.class);
                    boolean debit = "DEBIT".equals(rs.getString(3));
                    LocalDate on = rs.getObject(4, LocalDate.class);
                    long amount = rs.getLong(5);
                    if (to != null) {
                        out.computeIfAbsent(to, k -> new ArrayList<>()).add(new CardLine(on, -amount));
                    }
                    if (from != null && to == null) {
                        out.computeIfAbsent(from, k -> new ArrayList<>()).add(new CardLine(on, debit ? amount : -amount));
                    }
                    return null;
                }).list();
        return out;
    }

    static String budgetLabel(String category, String memberName) {
        String label = switch (category) {
            case "GROCERIES" -> "Groceries";
            case "EATING_OUT" -> "Eating out";
            case "ENTERTAINMENT" -> "Entertainment";
            case "TRANSPORT" -> "Transport";
            case "POCKET_MONEY" -> "Pocket money";
            case "PARENTS_POCKET" -> "Parents' pocket money";
            case "SHOPPING" -> "Shopping";
            case "HOME" -> "Home";
            case "HEALTH" -> "Health";
            case "CHARITY" -> "Charity";
            default -> category.charAt(0) + category.substring(1).toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        };
        return memberName == null ? label : label + ", " + memberName;
    }
}
