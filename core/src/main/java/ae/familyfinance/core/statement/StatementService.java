package ae.familyfinance.core.statement;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.budgets.BudgetService;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.plan.MoneyFacts;
import ae.familyfinance.core.plan.MoneyFacts.AccountFact;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The family's money statement, like a bank statement: every payment, refund, pay day, bill marked paid and move
 * between the family's own boxes (bank accounts, cards, cash) for one month, newest first, with what came in and what
 * went out. For all boxes, or for one box with its running balance.
 * <p>
 * Moves between boxes are not income or spending, so they never count in the totals for all boxes; for one box they are
 * shown apart (moved in, moved out). When a parent types a balance again, the gap between what they typed and what the
 * app had worked out is shown as it is: money that went or came without a payment saved for it.
 * Nothing here is new money maths: each line is a saved row, and the running balance follows the same rule as the
 * box's balance on Accounts ({@link MoneyFacts}).
 */
@Service
public class StatementService {

    /** How far back a parent can look. */
    static final int MONTHS_BACK = 12;

    /**
     * IN money came in (pay, a refund), OUT money went out (a payment, a bill marked paid), MOVE money moved between two
     * of the family's boxes, BALANCE a parent typed the balance (no money moved).
     */
    public enum Flow { IN, OUT, MOVE, BALANCE }

    /**
     * One line. {@code paymentId} is the saved payment's id when the line is one (it can be opened to correct it).
     * {@code amount} is always positive; {@code flow} (and for one box {@code intoBox}) says which way it went.
     * {@code balanceAfter}: the box's balance after this line, for one bank account or cash box, from when its balance
     * was last typed. {@code gap}: for a BALANCE line, what was typed less what the app had (null when nothing to compare).
     */
    public record Line(String key, LocalDate on, Flow flow, String kind, String title, String detail, MoneyView amount,
                       Boolean intoBox, String box, String toBox, String who, String source, UUID paymentId,
                       MoneyView balanceAfter, MoneyView gap, String note) {
    }

    public record Box(UUID id, String kind, String label) {
    }

    /**
     * {@code moneyIn} and {@code moneyOut} leave moves out. {@code movedIn} and {@code movedOut} are for one box only.
     * {@code unexplained}: the balance gaps this month added up (+ more money than the app expected, − less).
     * {@code balanceNow}: one bank or cash box's running balance today; for a card, what is on it as typed.
     */
    public record Statement(String month, String monthLabel, boolean running, String previous, String next,
                            UUID accountId, String accountKind, String scopeLabel, List<Box> boxes,
                            MoneyView moneyIn, MoneyView moneyOut, MoneyView net, MoneyView movedIn, MoneyView movedOut,
                            MoneyView unexplained, int unexplainedCount, MoneyView balanceNow, int count,
                            List<Line> lines) {
    }

    private final JdbcClient db;
    private final MoneyFacts facts;
    private final Clock clock;
    private volatile Boolean billLinkColumn;

    public StatementService(JdbcClient db, MoneyFacts facts, Clock clock) {
        this.db = db;
        this.facts = facts;
        this.clock = clock;
    }

    public YearMonth month(String text) {
        YearMonth now = YearMonth.now(clock);
        if (text == null || text.isBlank()) {
            return now;
        }
        YearMonth m;
        try {
            m = YearMonth.parse(text.strip());
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Give the month as 2026-12");
        }
        if (m.isAfter(now) || m.isBefore(now.minusMonths(MONTHS_BACK))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The statement goes back " + MONTHS_BACK + " months");
        }
        return m;
    }

    /** A saved row, before it is turned into a line. {@code at} orders lines on the same day, as they were saved. */
    private record Raw(String key, LocalDate on, OffsetDateTime at, Flow flow, String kind, String title, String detail,
                       long minor, UUID from, UUID to, String who, String source, UUID paymentId, Long gap, String note) {
    }

    private record Acct(UUID id, String kind, String label, String last4, String status) {
        String name() {
            return last4 == null ? label : label + " ···" + last4;
        }
    }

    @Transactional(readOnly = true)
    public Statement statement(CurrentMember me, UUID accountId, YearMonth month) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can see the family's statement");
        }
        UUID family = me.familyId();
        MoneyFacts.Snapshot snap = facts.load(family);
        String currency = snap.currency();
        LocalDate today = LocalDate.now(clock);
        boolean running = month.equals(YearMonth.from(today));
        LocalDate from = month.atDay(1);
        LocalDate to = running ? today : month.atEndOfMonth();

        Map<UUID, Acct> accts = new LinkedHashMap<>();
        db.sql("""
                SELECT id, kind, label, last4, status FROM money_account WHERE family_id = ?
                ORDER BY CASE kind WHEN 'BANK' THEN 0 WHEN 'CREDIT_CARD' THEN 1 ELSE 2 END, created_at, label
                """).param(family)
                .query((rs, n) -> accts.put(rs.getObject(1, UUID.class), new Acct(rs.getObject(1, UUID.class),
                        rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5))))
                .list();
        Acct box = null;
        if (accountId != null) {
            box = accts.get(accountId);
            if (box == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, "That account isn't one of the family's");
            }
        }
        List<Box> boxes = accts.values().stream().filter(a -> a.status().equals("ACTIVE"))
                .map(a -> new Box(a.id(), a.kind(), a.name())).toList();

        // Every saved row that moved money, from the start of the month (and for one box, all its rows since its balance
        // was typed, so the running balance can be worked out).
        AccountFact fact = box == null ? null
                : snap.accounts().stream().filter(a -> a.id().equals(accountId)).findFirst().orElse(null);
        boolean runningBalance = fact != null && !fact.isCard();
        LocalDate since = from;
        if (runningBalance && fact.asOf().isBefore(since)) {
            since = fact.asOf();
        }
        List<Raw> raws = new ArrayList<>();
        raws.addAll(payments(family, since, to));
        raws.addAll(payDays(family, since, to));
        raws.addAll(billsPaid(family, since, to));
        raws.addAll(balanceChecks(family, since, to));

        // Keep what belongs to the scope: everything, or what went into or out of one box
        List<Raw> scoped = new ArrayList<>();
        for (Raw r : raws) {
            if (box == null || accountId.equals(r.from()) || accountId.equals(r.to())) {
                scoped.add(r);
            }
        }
        scoped.sort(Comparator.comparing(Raw::on).thenComparing(Raw::at).thenComparing(Raw::key));

        // Running balance of one bank or cash box: from what was typed last, the same rows Accounts counts
        Map<String, Long> after = new HashMap<>();
        if (runningBalance) {
            OffsetDateTime typedAt = db.sql("SELECT balance_typed_at FROM money_account WHERE id = ?").param(accountId)
                    .query(OffsetDateTime.class).single();
            long balance = fact.typedMinor();
            for (Raw r : scoped) {
                if (r.flow() == Flow.BALANCE) {
                    if (r.at().isEqual(typedAt)) {
                        after.put(r.key(), balance);
                    }
                    continue;
                }
                if (r.at().isAfter(typedAt) && !r.on().isBefore(fact.asOf())) {
                    balance += into(r, accountId) ? r.minor() : -r.minor();
                    after.put(r.key(), balance);
                }
            }
        }

        long in = 0;
        long out = 0;
        long movedIn = 0;
        long movedOut = 0;
        long unexplained = 0;
        int unexplainedCount = 0;
        List<Line> lines = new ArrayList<>();
        for (Raw r : scoped) {
            if (r.on().isBefore(from)) {
                continue;
            }
            Boolean intoBox = box == null || r.flow() == Flow.BALANCE ? null : into(r, accountId);
            switch (r.flow()) {
                case IN -> in += r.minor();
                case OUT -> out += r.minor();
                case MOVE -> {
                    if (Boolean.TRUE.equals(intoBox)) {
                        movedIn += r.minor();
                    } else if (Boolean.FALSE.equals(intoBox)) {
                        movedOut += r.minor();
                    }
                }
                case BALANCE -> {
                    if (r.gap() != null && r.gap() != 0) {
                        unexplained += r.gap();
                        unexplainedCount++;
                    }
                }
            }
            String note = r.note();
            if (runningBalance && r.flow() != Flow.BALANCE && !after.containsKey(r.key()) && note == null) {
                note = "Already in the balance you typed";
            }
            Long bal = after.get(r.key());
            lines.add(new Line(r.key(), r.on(), r.flow(), r.kind(), r.title(), r.detail(),
                    MoneyView.of(new Money(r.minor(), currency)), intoBox,
                    r.from() == null ? null : name(accts, r.from()), r.to() == null ? null : name(accts, r.to()),
                    r.who(), r.source(), r.paymentId(), bal == null ? null : MoneyView.of(new Money(bal, currency)),
                    r.gap() == null ? null : MoneyView.of(new Money(r.gap(), currency)), note));
        }
        java.util.Collections.reverse(lines);

        YearMonth now = YearMonth.from(today);
        String previous = month.isAfter(now.minusMonths(MONTHS_BACK)) ? month.minusMonths(1).toString() : null;
        String next = month.isBefore(now) ? month.plusMonths(1).toString() : null;
        MoneyView balanceNow = fact == null ? null : MoneyView.of(new Money(fact.balanceMinor(), currency));
        return new Statement(month.toString(), month.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH)
                + (month.getYear() == today.getYear() ? "" : " " + month.getYear()), running, previous, next,
                box == null ? null : box.id(), box == null ? null : box.kind(),
                box == null ? "All accounts, cards and cash" : box.name(), boxes,
                view(in, currency), view(out, currency), view(in - out, currency),
                box == null ? null : view(movedIn, currency), box == null ? null : view(movedOut, currency),
                view(unexplained, currency), unexplainedCount, balanceNow, lines.size(), List.copyOf(lines));
    }

    private static boolean into(Raw r, UUID box) {
        if (r.flow() == Flow.MOVE) {
            return box.equals(r.to());
        }
        return r.flow() == Flow.IN;
    }

    private static MoneyView view(long minor, String currency) {
        return MoneyView.of(new Money(minor, currency));
    }

    private static String name(Map<UUID, Acct> accts, UUID id) {
        Acct a = accts.get(id);
        return a == null ? null : a.name();
    }

    /** Payments, refunds and moves (not duplicates, not the kids' own pocket-money spending). */
    private List<Raw> payments(UUID family, LocalDate from, LocalDate to) {
        return db.sql("""
                SELECT t.id, t.occurred_on, t.created_at, t.direction, t.category, t.description, t.merchant,
                       t.amount_minor, t.paid_from_account_id, t.transfer_to_account_id, m.display_name, t.source, d.kind
                FROM ledger_transaction t
                LEFT JOIN member m ON m.id = t.member_id
                LEFT JOIN source_document d ON d.id = t.source_document_id
                WHERE t.family_id = ? AND t.duplicate_of_id IS NULL
                  AND (m.id IS NULL OR m.role = 'PARENT' OR t.paid_from_account_id IS NOT NULL)
                  AND t.occurred_on BETWEEN ? AND ?
                """).params(family, from, to)
                .query((rs, n) -> {
                    UUID id = rs.getObject(1, UUID.class);
                    boolean credit = "CREDIT".equals(rs.getString(4));
                    String category = rs.getString(5);
                    String description = rs.getString(6);
                    String merchant = rs.getString(7);
                    UUID paidFrom = rs.getObject(9, UUID.class);
                    UUID transferTo = rs.getObject(10, UUID.class);
                    String source = BudgetService.source(rs.getString(12), rs.getString(13), false);
                    String title = merchant == null || merchant.isBlank() ? description : merchant;
                    if (transferTo != null) {
                        return new Raw("p" + id, rs.getObject(2, LocalDate.class), rs.getObject(3, OffsetDateTime.class),
                                Flow.MOVE, "MOVE", description, "CARD_PAYMENT".equals(category) ? "Card bill paid"
                                : "Moved between your boxes", rs.getLong(8), paidFrom, transferTo, rs.getString(11),
                                source, id, null, null);
                    }
                    return new Raw("p" + id, rs.getObject(2, LocalDate.class), rs.getObject(3, OffsetDateTime.class),
                            credit ? Flow.IN : Flow.OUT, credit ? "MONEY_IN" : "SPENT", title,
                            credit ? "Money in" : label(category), rs.getLong(8),
                            credit ? null : paidFrom, credit ? paidFrom : null, rs.getString(11), source, id, null,
                            paidFrom == null ? "No account or card was saved with it" : null);
                }).list();
    }

    /** Pay a parent said has arrived ("Yes, it's in"). With no account, it was already in the balance they typed. */
    private List<Raw> payDays(UUID family, LocalDate from, LocalDate to) {
        return db.sql("""
                SELECT r.income_id, r.pay_on, r.confirmed_at, i.name, COALESCE(r.amount_minor, i.amount_minor),
                       r.account_id, m.display_name
                FROM income_arrival r JOIN income i ON i.id = r.income_id
                LEFT JOIN member m ON m.id = r.confirmed_by
                WHERE i.family_id = ? AND r.pay_on BETWEEN ? AND ?
                  AND COALESCE(r.amount_minor, i.amount_minor) > 0
                """).params(family, from, to)
                .query((rs, n) -> {
                    UUID account = rs.getObject(6, UUID.class);
                    return new Raw("i" + rs.getObject(1, UUID.class) + rs.getObject(2, LocalDate.class),
                            rs.getObject(2, LocalDate.class), rs.getObject(3, OffsetDateTime.class), Flow.IN, "PAY",
                            rs.getString(4), "Pay arrived", rs.getLong(5), null, account, rs.getString(7), "You said it's in",
                            null, null, account == null ? "Already in the balance you typed" : null);
                }).list();
    }

    /**
     * Bills a parent marked as paid. From an account: it came off that box. With no account and no payment behind it:
     * paid before the balances were typed. One marked paid by a saved payment is that payment's line, so it is left out.
     */
    private List<Raw> billsPaid(UUID family, LocalDate from, LocalDate to) {
        String linked = billLinkColumn() ? " AND p.ledger_transaction_id IS NULL" : "";
        return db.sql("""
                SELECT p.commitment_id, p.due_on, p.confirmed_at, c.name, p.amount_minor, p.account_id, m.display_name,
                       p.paid_on
                FROM commitment_paid p JOIN commitment c ON c.id = p.commitment_id
                LEFT JOIN member m ON m.id = p.confirmed_by
                WHERE c.family_id = ? AND p.paid_on BETWEEN ? AND ? AND p.amount_minor > 0
                """ + linked).params(family, from, to)
                .query((rs, n) -> {
                    UUID account = rs.getObject(6, UUID.class);
                    return new Raw("b" + rs.getObject(1, UUID.class) + rs.getObject(2, LocalDate.class),
                            rs.getObject(8, LocalDate.class), rs.getObject(3, OffsetDateTime.class), Flow.OUT, "BILL",
                            rs.getString(4), "Bill paid", rs.getLong(5), account, null, rs.getString(7),
                            "Marked paid", null, null, account == null ? "Paid before you typed your balances" : null);
                }).list();
    }

    /**
     * Each time a balance was typed, with the gap between it and what the app had. A box typed before these were kept
     * shows its last typed balance (with nothing to compare).
     */
    private List<Raw> balanceChecks(UUID family, LocalDate from, LocalDate to) {
        List<Raw> out = new ArrayList<>(db.sql("""
                SELECT c.id, c.as_of, c.typed_at, c.how, c.typed_minor, c.app_minor, c.account_id, m.display_name,
                       a.kind
                FROM balance_check c JOIN money_account a ON a.id = c.account_id
                LEFT JOIN member m ON m.id = c.typed_by
                WHERE c.family_id = ? AND c.as_of BETWEEN ? AND ?
                """).params(family, from, to)
                .query((rs, n) -> balance("c" + rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class),
                        rs.getObject(3, OffsetDateTime.class), rs.getString(4), rs.getLong(5),
                        rs.getObject(6, Long.class), rs.getObject(7, UUID.class), rs.getString(8),
                        "CREDIT_CARD".equals(rs.getString(9))))
                .list());
        out.addAll(db.sql("""
                SELECT a.id, a.balance_as_of, a.balance_typed_at, a.balance_minor, a.kind
                FROM money_account a
                WHERE a.family_id = ? AND a.status = 'ACTIVE' AND a.balance_as_of BETWEEN ? AND ?
                  AND NOT EXISTS (SELECT 1 FROM balance_check c WHERE c.account_id = a.id AND c.typed_at = a.balance_typed_at)
                """).params(family, from, to)
                .query((rs, n) -> balance("a" + rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class),
                        rs.getObject(3, OffsetDateTime.class), "TYPED", rs.getLong(4), null,
                        rs.getObject(1, UUID.class), null, "CREDIT_CARD".equals(rs.getString(5))))
                .list());
        return out;
    }

    private static Raw balance(String key, LocalDate on, OffsetDateTime at, String how, long typed, Long app,
                               UUID account, String who, boolean card) {
        String title = switch (how) {
            case "OPENED" -> card ? "Card added" : "Account added";
            case "START_OVER" -> "Balance typed when starting over";
            case "STATEMENT" -> "Balance from a statement";
            default -> card ? "What's on the card, typed" : "Balance typed";
        };
        Long gap = app == null ? null : typed - app;
        String note = null;
        if (gap != null && gap != 0) {
            note = gap < 0
                    ? "Less than the app expected: this money went without a payment saved for it"
                    : "More than the app expected: this money came in without anything saved for it";
        } else if (gap != null) {
            note = "Matched what the app expected";
        }
        return new Raw(key, on, at, Flow.BALANCE, "BALANCE", title, card ? "Spent on the card" : "Balance", typed,
                account, null, who, null, null, gap, note);
    }

    /** Whether bills marked paid can point at the payment that paid them (added with the bill matching change). */
    private boolean billLinkColumn() {
        Boolean known = billLinkColumn;
        if (known == null) {
            known = db.sql("""
                    SELECT count(*) > 0 FROM information_schema.columns
                    WHERE table_name = 'commitment_paid' AND column_name = 'ledger_transaction_id'
                    """).query(Boolean.class).single();
            billLinkColumn = known;
        }
        return known;
    }

    static String label(String category) {
        return switch (category) {
            case "DEBT" -> "Paying off a debt";
            case "HOTEL" -> "Hotel";
            case "POCKET_MONEY" -> "Pocket money";
            case "CARD_PAYMENT" -> "Card bill paid";
            case "TRANSFER" -> "Moved between your boxes";
            case "UNCATEGORISED", "OTHER" -> "Other";
            default -> BudgetService.label(category);
        };
    }
}
