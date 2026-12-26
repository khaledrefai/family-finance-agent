package ae.familyfinance.core.freshstart;

import ae.familyfinance.core.statement.BalanceChecks;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.budgets.BudgetService;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.freshstart.FreshStartEngine.AccountIn;
import ae.familyfinance.core.freshstart.FreshStartEngine.BudgetIn;
import ae.familyfinance.core.freshstart.FreshStartEngine.BudgetLine;
import ae.familyfinance.core.freshstart.FreshStartEngine.Plan;
import ae.familyfinance.core.freshstart.FreshStartEngine.Progress;
import ae.familyfinance.core.freshstart.FreshStartEngine.Spent;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.plan.Amounts;
import ae.familyfinance.core.plan.Cashflow.UntilNextIncome;
import ae.familyfinance.core.plan.CashflowEngine;
import ae.familyfinance.core.plan.CashflowEngine.Due;
import ae.familyfinance.core.plan.MoneyFacts;
import ae.familyfinance.core.plan.MoneyFacts.AccountFact;
import ae.familyfinance.core.plan.MoneyFacts.Snapshot;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * "Start over" for a family that lost track: what is really in the accounts now, the spending the app can't place,
 * and a fresh plan until pay day. Logins, kids' stars, goals, bills and past payments all stay as they are.
 */
@Service
public class FreshStartService {

    /** Spending the app can't place: a payment with no budget, so this month's totals are true. */
    public static final String UNPLACED = "UNPLACED";

    /** What a parent typed for one account or cash; blank means "the same as the app expects". */
    public record Count(UUID accountId, String balance) {
    }

    public record Started(Plan plan, Progress progress) {
    }

    private final JdbcClient db;
    private final MoneyFacts facts;
    private final Clock clock;
    private final BalanceChecks checks;

    public FreshStartService(JdbcClient db, MoneyFacts facts, Clock clock, BalanceChecks checks) {
        this.db = db;
        this.facts = facts;
        this.clock = clock;
        this.checks = checks;
    }

    /** The fresh plan for these balances, saved nowhere. */
    @Transactional(readOnly = true)
    public Plan preview(CurrentMember me, List<Count> counts) {
        return preview(me, counts, false);
    }

    /** {@code payIn}: the parent said a pay day's money that has come is already in what they typed. */
    @Transactional(readOnly = true)
    public Plan preview(CurrentMember me, List<Count> counts, boolean payIn) {
        requireParent(me);
        return plan(facts.load(me.familyId()), counts, payIn);
    }

    /**
     * Starts over: today's balances are saved, the gap per account is saved as "Not sure where", and the fresh plan
     * replaces any open one.
     */
    @Transactional
    public Started start(CurrentMember me, List<Count> counts) {
        return start(me, counts, false);
    }

    @Transactional
    public Started start(CurrentMember me, List<Count> counts, boolean payIn) {
        requireParent(me);
        UUID family = me.familyId();
        Snapshot s = facts.load(family);
        Plan p = plan(s, counts, payIn);
        if (payIn) {
            // "It's in": Today and the plan stop adding that pay too
            for (CashflowEngine.PayPending pay : s.engine().payPending()) {
                db.sql("""
                        INSERT INTO income_arrival (income_id, pay_on, confirmed_by) VALUES (?, ?, ?)
                        ON CONFLICT (income_id, pay_on) DO NOTHING
                        """).params(pay.incomeId(), pay.on(), me.memberId()).update();
            }
        }
        LocalDate today = p.today();
        UUID id = UUID.randomUUID();

        java.util.Map<UUID, Long> app = checks.appBalances(family);
        for (FreshStartEngine.AccountLine a : p.accounts()) {
            db.sql("UPDATE money_account SET balance_minor = ?, balance_as_of = ?, balance_typed_at = now() WHERE id = ? AND family_id = ?")
                    .params(a.now().minor(), today, a.accountId(), family).update();
            checks.record(family, a.accountId(), a.now().minor(), app.get(a.accountId()), today, me.memberId(),
                    BalanceChecks.How.START_OVER);
            if (a.unplaced().minor() > 0) {
                db.sql("""
                        INSERT INTO ledger_transaction (id, family_id, member_id, occurred_on, description, category,
                                                        direction, amount_minor, currency, duplicate_hash, source,
                                                        paid_from_account_id)
                        VALUES (?, ?, ?, ?, ?, ?, 'DEBIT', ?, ?, ?, 'MANUAL', ?)
                        """).params(UUID.randomUUID(), family, me.memberId(), today,
                                "Spending we can't place (found when starting over)", UNPLACED, a.unplaced().minor(),
                                s.currency(), hash(id, a.accountId()), a.accountId())
                        .update();
            }
        }
        db.sql("UPDATE fresh_start SET ended_at = now() WHERE family_id = ? AND ended_at IS NULL").param(family).update();
        db.sql("""
                INSERT INTO fresh_start (id, family_id, started_on, until_on, currency, money_now_minor, unplaced_minor,
                                         must_pay_minor, left_minor, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """).params(id, family, today, p.until(), s.currency(), p.moneyNow().minor(), p.unplaced().minor(),
                        p.mustPay().minor(), p.left().minor(), me.memberId())
                .update();
        int pos = 0;
        for (BudgetLine l : p.lines()) {
            db.sql("""
                    INSERT INTO fresh_start_line (fresh_start_id, category, label, essential, amount_minor, position)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """).params(id, l.category(), l.label(), l.essential(), l.amount().minor(), pos++).update();
        }
        return new Started(p, progress(family, today).orElseThrow());
    }

    /** How the open fresh plan is going, or empty when there is none (or its pay day has come). */
    @Transactional(readOnly = true)
    public java.util.Optional<Progress> current(CurrentMember me) {
        requireParent(me);
        return progress(me.familyId(), LocalDate.now(clock));
    }

    /** Ends the open fresh plan early: the usual budgets carry on. Balances and the saved gap stay. */
    @Transactional
    public void end(CurrentMember me) {
        requireParent(me);
        db.sql("UPDATE fresh_start SET ended_at = now() WHERE family_id = ? AND ended_at IS NULL")
                .param(me.familyId()).update();
    }

    // ------------------------------------------------------------------ the facts

    Plan plan(Snapshot s, List<Count> counts, boolean payIn) {
        Map<UUID, String> typed = new HashMap<>();
        for (Count c : counts == null ? List.<Count>of() : counts) {
            if (c.accountId() != null && c.balance() != null && !c.balance().isBlank()) {
                typed.put(c.accountId(), c.balance());
            }
        }
        List<AccountFact> spendable = s.accounts().stream().filter(AccountFact::isSpendable).toList();
        if (spendable.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Add your bank account or cash first, then start over");
        }
        for (UUID id : typed.keySet()) {
            if (spendable.stream().noneMatch(a -> a.id().equals(id))) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Type what is in a current account or cash, not a card or savings");
            }
        }
        if (typed.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Type what is in at least one account or your cash now");
        }

        Map<UUID, Long> since = recordedSince(s.familyId(), s.today());
        List<AccountIn> accounts = new ArrayList<>();
        for (AccountFact a : spendable) {
            long recorded = since.getOrDefault(a.id(), 0L);
            String text = typed.get(a.id());
            long now = text == null ? a.typedMinor() - recorded : amount(text, s.currency(), a.label());
            accounts.add(new AccountIn(a.id(), a.label(), a.last4(), a.typedMinor(), a.asOf(), recorded, now));
        }
        long savings = s.accounts().stream().filter(a -> "BANK".equals(a.kind()) && a.savings())
                .mapToLong(AccountFact::balanceMinor).sum();
        UntilNextIncome next = s.engine().summary().untilNextIncome();
        LocalDate payOn = next == null ? null : next.nextIncomeOn();
        LocalDate until = payOn != null ? payOn.minusDays(1) : s.today().withDayOfMonth(s.today().lengthOfMonth());
        List<BudgetIn> budgets = db.sql("""
                SELECT category, limit_minor FROM budget
                WHERE family_id = ? AND member_id IS NULL AND period = 'MONTHLY'
                """).param(s.familyId())
                .query((rs, n) -> new BudgetIn(rs.getString(1), BudgetService.label(rs.getString(1)), rs.getLong(2)))
                .list();
        List<Due> coming = payIn ? List.of() : s.engine().payPending().stream()
                .map(x -> new Due(x.name(), x.on(), x.amount(), x.on().equals(s.today()) ? "Pay day today, not in yet"
                        : "Not in the account yet"))
                .toList();
        List<Due> dues = new ArrayList<>(s.engine().duesUntil(until));
        // Money kept for tax in these accounts isn't money to live on: it is set aside first, like a bill
        if (s.tax().active() && !s.tax().keptApart() && s.tax().pot().heldInAccounts().isPositive()) {
            dues.add(0, new Due("Tax pot", s.today().plusDays(1), s.tax().pot().heldInAccounts(), "Kept for tax, not to spend"));
        }
        return FreshStartEngine.plan(new FreshStartEngine.Facts(s.today(), s.currency(), payOn,
                next == null ? null : next.nextIncomeLabel(), accounts, dues, budgets, savings,
                coming));
    }

    /** Net payments recorded from each account after the day its balance was last typed (refunds and moves in count back). */
    private Map<UUID, Long> recordedSince(UUID family, LocalDate today) {
        Map<UUID, Long> out = new HashMap<>();
        db.sql("""
                SELECT x.account_id, sum(x.minor)
                FROM (SELECT t.paid_from_account_id AS account_id, t.occurred_on,
                             CASE WHEN t.direction = 'DEBIT' THEN t.amount_minor ELSE -t.amount_minor END AS minor
                      FROM ledger_transaction t WHERE t.family_id = ? AND t.duplicate_of_id IS NULL
                      UNION ALL -- money moved in from another account (cash taken out of the bank) counts back
                      SELECT t.transfer_to_account_id, t.occurred_on, -t.amount_minor
                      FROM ledger_transaction t WHERE t.family_id = ? AND t.duplicate_of_id IS NULL
                        AND t.transfer_to_account_id IS NOT NULL) x
                JOIN money_account a ON a.id = x.account_id
                WHERE x.occurred_on > a.balance_as_of AND x.occurred_on <= ?
                GROUP BY x.account_id
                """).params(family, family, today)
                .query((rs, n) -> out.put(rs.getObject(1, UUID.class), rs.getLong(2))).list();
        return out;
    }

    private java.util.Optional<Progress> progress(UUID family, LocalDate today) {
        record Open(UUID id, LocalDate startedOn, LocalDate until, String currency, long left, long unplaced) {
        }
        var open = db.sql("""
                SELECT id, started_on, until_on, currency, left_minor, unplaced_minor FROM fresh_start
                WHERE family_id = ? AND ended_at IS NULL AND until_on >= ?
                """).params(family, today)
                .query((rs, n) -> new Open(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class),
                        rs.getObject(3, LocalDate.class), rs.getString(4), rs.getLong(5), rs.getLong(6)))
                .optional();
        if (open.isEmpty()) {
            return java.util.Optional.empty();
        }
        Open o = open.get();
        // The parents' spending since the start, in the plan's budgets (bills and "Not sure where" don't count)
        Map<String, Long> spent = new HashMap<>();
        db.sql("""
                SELECT t.category, sum(t.amount_minor)
                FROM ledger_transaction t LEFT JOIN member m ON m.id = t.member_id
                WHERE t.family_id = ? AND t.direction = 'DEBIT' AND t.duplicate_of_id IS NULL
                  AND t.transfer_to_account_id IS NULL AND (m.id IS NULL OR m.role = 'PARENT')
                  AND t.category <> ? AND t.occurred_on BETWEEN ? AND ?
                GROUP BY t.category
                """).params(family, UNPLACED, o.startedOn(), today)
                .query((rs, n) -> spent.put(rs.getString(1), rs.getLong(2))).list();
        long all = spent.values().stream().mapToLong(Long::longValue).sum();
        List<Spent> lines = db.sql("""
                SELECT category, label, amount_minor FROM fresh_start_line WHERE fresh_start_id = ? ORDER BY position
                """).param(o.id())
                .query((rs, n) -> {
                    String c = rs.getString(1);
                    // With no budgets, the one "Everyday spending" line counts everything
                    long sp = FreshStartEngine.EVERYDAY.equals(c) ? all : spent.getOrDefault(c, 0L);
                    return new Spent(c, rs.getString(2), rs.getLong(3), sp);
                })
                .list();
        return java.util.Optional.of(FreshStartEngine.progress(o.id(), o.startedOn(), o.until(), today, o.currency(),
                o.left(), o.unplaced(), lines));
    }

    private static long amount(String text, String currency, String label) {
        String t = text.trim().replace(",", "");
        if (t.matches("0+(\\.0+)?")) {
            return 0;
        }
        return Amounts.parse(t, currency, "amount in " + label).minor();
    }

    private static String hash(UUID freshStart, UUID account) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(("unplaced|" + freshStart + "|" + account).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void requireParent(CurrentMember me) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can start the family's plan over");
        }
    }
}
