package ae.familyfinance.core.homeneeds;

import ae.familyfinance.core.accounts.AccountService;
import ae.familyfinance.core.accounts.AccountService.NewPayment;
import ae.familyfinance.core.accounts.AccountService.PaymentView;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.common.ClockConfig;
import ae.familyfinance.core.homeneeds.HomeNeedsEngine.Checked;
import ae.familyfinance.core.homeneeds.HomeNeedsEngine.Fit;
import ae.familyfinance.core.homeneeds.HomeNeedsEngine.Need;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.plan.Amounts;
import ae.familyfinance.core.plan.Cashflow;
import ae.familyfinance.core.plan.MoneyFacts;
import ae.familyfinance.core.pricing.PricingService;
import ae.familyfinance.core.pricing.PricingService.ChosenOffer;
import ae.familyfinance.core.pricing.PricingService.Comparison;
import ae.familyfinance.core.pricing.PurchaseIntent;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Home needs put off for lack of money (GET/POST /api/home-needs). The list is the parents' own, in their order.
 * <ol>
 *   <li>The money engine says what is free until the next pay day; {@link HomeNeedsEngine} says which needs fit in it.</li>
 *   <li>"Find the best price" runs the usual price search for the need's name and keeps the best offer on it.</li>
 *   <li>"I bought it" records one HOME payment (the offer's total and shop, or what the parent typed) and links it,
 *       so Undo takes the payment back and puts the need back on the list.</li>
 * </ol>
 * Parents only. Nothing is paid by the app: the parent pays on the shop's own page.
 */
@Service
public class HomeNeedsService {

    static final int MAX_WAITING = 40;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH);

    /**
     * One need. {@code price} is the best price found, else the estimate; {@code fit} what the engine says;
     * {@code freeAfter} what stays free once this and the fitting ones above it are bought.
     */
    public record NeedView(UUID id, String name, MoneyView estimate, MoneyView best, String bestStore, String bestTitle,
                           String bestLink, OffsetDateTime pricedAt, MoneyView price, LocalDate plannedFor,
                           String waitingSince, int monthsWaiting, Fit fit, MoneyView freeAfter, String status,
                           LocalDate boughtOn, UUID paymentId) {
    }

    /**
     * @param free       free until the next pay day, from the money engine
     * @param nextPayOn  the next pay day (null with no income)
     * @param fitCount   how many waiting needs fit together now
     * @param fitTotal   what they cost together
     * @param freeLeft   what stays free after them
     * @param bought     needs bought in the last two months, newest first
     * @param facts      every sentence (and number) the app or an agent may say about the list
     */
    public record Board(MoneyView free, LocalDate nextPayOn, List<NeedView> waiting, int fitCount, MoneyView fitTotal,
                        MoneyView freeLeft, List<NeedView> bought, List<String> facts) {
    }

    public record Priced(Comparison comparison, Board board) {
    }

    public record Bought(PaymentView payment, Board board) {
    }

    private record Row(UUID id, String name, Long estimate, LocalDate plannedFor, String status, Long best, String bestStore,
                       String bestTitle, String bestLink, OffsetDateTime pricedAt, LocalDate boughtOn, UUID paymentId) {

        Long price() {
            return best != null ? best : estimate;
        }
    }

    private final JdbcClient db;
    private final MoneyFacts moneyFacts;
    private final PricingService pricing;
    private final AccountService accounts;
    private final Clock clock;

    public HomeNeedsService(JdbcClient db, MoneyFacts moneyFacts, PricingService pricing, AccountService accounts,
                            Clock clock) {
        this.db = db;
        this.moneyFacts = moneyFacts;
        this.pricing = pricing;
        this.accounts = accounts;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- the list

    @Transactional(readOnly = true)
    public Board board(CurrentMember me) {
        requireParent(me);
        MoneyFacts.Snapshot s = moneyFacts.load(me.familyId());
        String cur = s.currency();
        Cashflow.UntilNextIncome u = s.engine().summary().untilNextIncome();
        Money free = new Money(u == null ? 0 : u.free().minor(), cur);
        LocalDate nextPay = u == null ? null : u.nextIncomeOn();

        List<Row> waiting = rows(me.familyId(), "status = 'WAITING' ORDER BY position, created_at");
        List<Row> bought = rows(me.familyId(), "status = 'BOUGHT' AND bought_on >= ? ORDER BY bought_on DESC, created_at DESC LIMIT 5",
                LocalDate.now(clock).minusMonths(2));
        HomeNeedsEngine.Result r = HomeNeedsEngine.check(
                waiting.stream().map(w -> new Need(w.id(), w.price() == null ? null : new Money(w.price(), cur))).toList(), free);
        Map<UUID, Checked> checked = r.needs().stream().collect(Collectors.toMap(Checked::id, Function.identity()));

        List<NeedView> waitingViews = waiting.stream().map(w -> view(w, checked.get(w.id()), cur)).toList();
        List<NeedView> boughtViews = bought.stream().map(b -> view(b, null, cur)).toList();
        return new Board(MoneyView.of(free), nextPay, waitingViews, r.fitCount(), MoneyView.of(r.fitTotal()),
                MoneyView.of(r.freeLeft()), boughtViews, facts(waitingViews, r, free, nextPay, u));
    }

    private List<Row> rows(UUID family, String where, Object... more) {
        List<Object> params = new ArrayList<>();
        params.add(family);
        params.addAll(List.of(more));
        return db.sql("""
                SELECT id, name, estimate_minor, planned_for, status, best_minor, best_store, best_title, best_link,
                       priced_at, bought_on, payment_id
                FROM home_need WHERE family_id = ? AND\s""" + where)
                .params(params)
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), (Long) rs.getObject(3),
                        rs.getObject(4, LocalDate.class), rs.getString(5), (Long) rs.getObject(6), rs.getString(7),
                        rs.getString(8), rs.getString(9), at(rs.getTimestamp(10)), rs.getObject(11, LocalDate.class),
                        rs.getObject(12, UUID.class)))
                .list();
    }

    private static OffsetDateTime at(Timestamp t) {
        return t == null ? null : t.toInstant().atZone(ClockConfig.UAE).toOffsetDateTime();
    }

    private NeedView view(Row w, Checked c, String cur) {
        LocalDate thisMonth = LocalDate.now(clock).withDayOfMonth(1);
        int months = (int) Math.max(0, ChronoUnit.MONTHS.between(w.plannedFor().withDayOfMonth(1), thisMonth));
        return new NeedView(w.id(), w.name(), mv(w.estimate(), cur), mv(w.best(), cur), w.bestStore(), w.bestTitle(),
                w.bestLink(), w.pricedAt(), mv(w.price(), cur), w.plannedFor(),
                months == 0 ? null : w.plannedFor().format(MONTH), months,
                c == null ? null : c.fit(), c == null || c.freeAfter() == null ? null : MoneyView.of(c.freeAfter()),
                w.status(), w.boughtOn(), w.paymentId());
    }

    private static MoneyView mv(Long minor, String cur) {
        return minor == null ? null : MoneyView.of(new Money(minor, cur));
    }

    private static List<String> facts(List<NeedView> waiting, HomeNeedsEngine.Result r, Money free, LocalDate nextPay,
                                      Cashflow.UntilNextIncome u) {
        List<String> facts = new ArrayList<>();
        if (waiting.isEmpty()) {
            facts.add("Nothing is waiting. Things you put off for the home land here, and the app says when they fit.");
            return facts;
        }
        String until = nextPay == null ? "now" : "until pay day on " + nextPay.format(DAY);
        facts.add(free.isPositive()
                ? MoneyView.of(free).text() + " is free " + until + ", after the bills and budgets."
                : "Nothing is free " + until + " after the bills and budgets, so the home needs wait.");
        if (u != null && u.payPending() != null && !u.payPending().isEmpty()) {
            facts.add(u.payPending().get(0).name() + " isn't in the account yet, so only the money there now counts.");
        }
        if (r.fitCount() > 0) {
            List<String> names = waiting.stream().filter(n -> n.fit() == Fit.FITS || n.fit() == Fit.TIGHT)
                    .map(NeedView::name).toList();
            facts.add((r.fitCount() == waiting.size() ? "All of them fit: " : r.fitCount() + " of " + waiting.size() + " fit now: ")
                      + String.join(", ", names) + ", " + MoneyView.of(r.fitTotal()).text() + " together, leaving "
                      + MoneyView.of(r.freeLeft()).text() + " free.");
        } else if (free.isPositive()) {
            facts.add("None of them fits yet.");
        }
        long noPrice = waiting.stream().filter(n -> n.fit() == Fit.NO_PRICE).count();
        if (noPrice > 0) {
            facts.add(noPrice + (noPrice == 1 ? " has" : " have") + " no price yet: find the best price to check it.");
        }
        return facts;
    }

    // ---------------------------------------------------------------- adding and changing

    @Transactional
    public Board add(CurrentMember me, String name, String estimate, YearMonth plannedFor) {
        requireParent(me);
        String clean = clean(name);
        String cur = currency(me.familyId());
        Money est = Amounts.parseOptional(estimate, cur, "estimate");
        if (est != null && !est.isPositive()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The estimate must be more than zero");
        }
        YearMonth now = YearMonth.now(clock);
        YearMonth month = plannedFor == null ? now : plannedFor;
        if (month.isAfter(now)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Pick this month or one before it");
        }
        Integer count = db.sql("SELECT count(*) FROM home_need WHERE family_id = ? AND status = 'WAITING'")
                .param(me.familyId()).query(Integer.class).single();
        if (count >= MAX_WAITING) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The list is full. Remove something you no longer need first");
        }
        Integer same = db.sql("SELECT count(*) FROM home_need WHERE family_id = ? AND status = 'WAITING' AND lower(name) = lower(?)")
                .params(me.familyId(), clean).query(Integer.class).single();
        if (same > 0) {
            throw new ApiException(HttpStatus.CONFLICT, clean + " is already on the list");
        }
        db.sql("""
                INSERT INTO home_need (family_id, name, estimate_minor, planned_for, position, added_by)
                VALUES (?, ?, ?, ?, (SELECT coalesce(max(position), 0) + 1 FROM home_need WHERE family_id = ?), ?)
                """).params(me.familyId(), clean, est == null ? null : est.minor(), month.atDay(1), me.familyId(),
                me.memberId()).update();
        return board(me);
    }

    /** Left-out fields stay as they are. {@code up}: move it one place up the list. An empty estimate clears it. */
    @Transactional
    public Board change(CurrentMember me, UUID id, String name, String estimate, boolean up) {
        requireParent(me);
        Row r = waiting(me, id);
        String cur = currency(me.familyId());
        if (name != null) {
            db.sql("UPDATE home_need SET name = ? WHERE id = ?").params(clean(name), id).update();
        }
        if (estimate != null) {
            Money est = Amounts.parseOptional(estimate, cur, "estimate");
            if (est != null && !est.isPositive()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "The estimate must be more than zero");
            }
            db.sql("UPDATE home_need SET estimate_minor = ? WHERE id = ?").params(est == null ? null : est.minor(), id).update();
        }
        if (up) {
            List<UUID> order = db.sql("SELECT id FROM home_need WHERE family_id = ? AND status = 'WAITING' ORDER BY position, created_at")
                    .param(me.familyId()).query(UUID.class).list();
            int i = order.indexOf(r.id());
            if (i > 0) {
                List<UUID> moved = new ArrayList<>(order);
                moved.set(i, order.get(i - 1));
                moved.set(i - 1, r.id());
                for (int p = 0; p < moved.size(); p++) {
                    db.sql("UPDATE home_need SET position = ? WHERE id = ?").params(p + 1, moved.get(p)).update();
                }
            }
        }
        return board(me);
    }

    @Transactional
    public Board remove(CurrentMember me, UUID id) {
        requireParent(me);
        waiting(me, id);
        db.sql("UPDATE home_need SET status = 'REMOVED' WHERE id = ?").param(id).update();
        return board(me);
    }

    // ---------------------------------------------------------------- the best price

    /** The usual price search for the need's name; the best offer is kept on the need. No transaction: it searches. */
    public Priced price(CurrentMember me, UUID id, UUID paidFromAccountId) {
        requireParent(me);
        Row r = waiting(me, id);
        Comparison c = pricing.compare(me, new PurchaseIntent(r.name(), null, null, null, null, r.name()), null,
                paidFromAccountId);
        if (c.best() != null) {
            db.sql("""
                    UPDATE home_need SET best_minor = ?, best_store = ?, best_title = ?, best_link = ?, comparison_id = ?,
                           priced_at = now() WHERE id = ?
                    """).params(c.best().total().minor(), cut(c.best().store(), 120), cut(c.best().title(), 300),
                    cut(c.best().link(), 2000), c.id(), id).update();
        }
        return new Priced(c, board(me));
    }

    // ---------------------------------------------------------------- bought, and Undo

    /**
     * Records the HOME payment and marks the need bought. With {@code comparisonId} and {@code offerKey} the amount and
     * shop are the core's from that saved comparison; otherwise {@code amount} (what was paid) is needed.
     */
    @Transactional
    public Bought bought(CurrentMember me, UUID id, UUID comparisonId, String offerKey, String amount, String store,
                         UUID paidFromAccountId) {
        requireParent(me);
        Row r = waiting(me, id);
        String cur = currency(me.familyId());
        String paid;
        String shop;
        if (comparisonId != null && offerKey != null) {
            ChosenOffer o = pricing.chosen(me, comparisonId, offerKey);
            paid = o.offer().total().minor() / 100 + "." + String.format("%02d", o.offer().total().minor() % 100);
            shop = o.offer().store();
        } else {
            Money m = Amounts.parseOptional(amount, cur, "amount");
            if (m == null || !m.isPositive()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Say what you paid for it");
            }
            paid = amount.trim();
            shop = store == null || store.isBlank() ? null : cut(store.trim(), 80);
        }
        PaymentView p = accounts.logPayment(me, new NewPayment(paid, r.name(), shop, "HOME", paidFromAccountId, null, null, null));
        db.sql("UPDATE home_need SET status = 'BOUGHT', bought_on = ?, payment_id = ? WHERE id = ?")
                .params(p.occurredOn(), p.id(), id).update();
        return new Bought(p, board(me));
    }

    /** Takes back the payment "I bought it" recorded and puts the need back on the list. */
    @Transactional
    public Board undoBought(CurrentMember me, UUID id) {
        requireParent(me);
        Row r = db.sql("SELECT payment_id FROM home_need WHERE id = ? AND family_id = ? AND status = 'BOUGHT'")
                .params(id, me.familyId())
                .query((rs, n) -> new Row(id, null, null, null, null, null, null, null, null, null, null,
                        rs.getObject(1, UUID.class)))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "That isn't on the bought list"));
        db.sql("UPDATE home_need SET status = 'WAITING', bought_on = NULL, payment_id = NULL WHERE id = ?").param(id).update();
        if (r.paymentId() != null) {
            accounts.deletePayment(me, r.paymentId());
        }
        return board(me);
    }

    // ---------------------------------------------------------------- helpers

    private Row waiting(CurrentMember me, UUID id) {
        return rows(me.familyId(), "id = ? AND status = 'WAITING'", id).stream().findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "That isn't on the home needs list"));
    }

    private String currency(UUID family) {
        return db.sql("SELECT currency FROM family WHERE id = ?").param(family).query(String.class).single();
    }

    private static String clean(String name) {
        String n = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (n.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Say what it is");
        }
        if (n.length() > 120) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Keep the name short");
        }
        return n;
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static void requireParent(CurrentMember me) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can see and change the home needs");
        }
    }
}
