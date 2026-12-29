package ae.familyfinance.core.orders;

import ae.familyfinance.core.accounts.AccountService;
import ae.familyfinance.core.accounts.AccountService.NewPayment;
import ae.familyfinance.core.accounts.AccountService.PaymentView;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.common.ClockConfig;
import ae.familyfinance.core.homeneeds.HomeNeedsService;
import ae.familyfinance.core.homeneeds.HomeNeedsService.Board;
import ae.familyfinance.core.homeneeds.HomeNeedsService.Bought;
import ae.familyfinance.core.meals.GroceryShopEngine;
import ae.familyfinance.core.meals.GroceryShopEngine.Line;
import ae.familyfinance.core.meals.GroceryShopEngine.Pick;
import ae.familyfinance.core.meals.GroceryShopService;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.pricing.PricingService;
import ae.familyfinance.core.pricing.PricingService.ChosenOffer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * "Buy it for me", as a demo (POST /api/orders/...). The app places a pretend order at the shop the price search
 * found: no shop is contacted and no money moves. It records the family's payment for it (Home or Groceries), so
 * the budgets, the statement and the home needs list change as if it were bought, and Cancel takes it all back.
 * Real orders need the shops' partner agreements, after the championship. Parents only, in the app: an agent can
 * suggest an order but never place one.
 */
@Service
public class DemoOrderService {

    static final String DEMO_NOTE = "Demo order: no real order was sent to the shop and no money moved. "
                                    + "The payment is recorded in the app so the budgets show it.";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record Item(String name, String store, String title, long packs, long costMinor, String link) {
    }

    public record ItemView(String name, String store, String title, long packs, MoneyView cost, String link) {
    }

    /** {@code left}: lines of the list that no shop had (groceries), to buy somewhere else. */
    public record OrderView(UUID id, String kind, String ref, String store, List<ItemView> items, MoneyView total,
                            String status, LocalDate arrivesOn, String paidFrom, UUID homeNeedId, UUID paymentId,
                            OffsetDateTime placedAt, List<String> left, String note, String warning) {
    }

    public record HomeOrder(OrderView order, Board board) {
    }

    private final JdbcClient db;
    private final ObjectMapper json;
    private final Clock clock;
    private final HomeNeedsService needs;
    private final GroceryShopService groceries;
    private final PricingService pricing;
    private final AccountService accounts;

    public DemoOrderService(JdbcClient db, ObjectMapper json, Clock clock, HomeNeedsService needs,
                            GroceryShopService groceries, PricingService pricing, AccountService accounts) {
        this.db = db;
        this.json = json;
        this.clock = clock;
        this.needs = needs;
        this.groceries = groceries;
        this.pricing = pricing;
        this.accounts = accounts;
    }

    // ---------------------------------------------------------------- a home need

    /** Orders the offer the need's price search found, and marks the need bought (its payment under Home). */
    @Transactional
    public HomeOrder homeNeed(CurrentMember me, UUID needId, UUID comparisonId, String offerKey, UUID paidFromAccountId) {
        requireParent(me);
        if (comparisonId == null || offerKey == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Find the best price first, then pick the offer to order");
        }
        ChosenOffer o = pricing.chosen(me, comparisonId, offerKey);
        Bought b = needs.bought(me, needId, comparisonId, offerKey, null, null, paidFromAccountId);
        PaymentView p = b.payment();
        Item item = new Item(p.description(), o.offer().store(), o.offer().title(), 1, o.offer().total().minor(),
                o.offer().link());
        UUID id = insert(me, "HOME_NEED", o.offer().store(), List.of(item), p.amount().minor(), p.amount().currency(),
                LocalDate.now(clock).plusDays(3), needId, p);
        Board board = needs.board(me);
        return new HomeOrder(view(me, id, List.of(), p.warning()), board);
    }

    // ---------------------------------------------------------------- this week's groceries

    /**
     * Orders this week's list: at the cheapest shop for each line ({@code store} null), or all at one shop. The prices
     * are the same searches the parent just saw (reused for a week), so ordering costs no new search. Lines no shop
     * (or not that shop) has are left out and listed, to buy somewhere else.
     */
    @Transactional
    public OrderView groceries(CurrentMember me, List<String> extras, String store, UUID paidFromAccountId) {
        requireParent(me);
        GroceryShopService.Priced priced = groceries.priced(me, extras);
        List<Item> items = new ArrayList<>();
        List<String> left = new ArrayList<>();
        Set<String> shops = new LinkedHashSet<>();
        String cur = null;
        long total = 0;
        for (Line l : priced.result().lines()) {
            Pick p = store == null || store.isBlank() ? l.best() : l.at(store);
            if (p == null) {
                left.add(l.want().name());
                continue;
            }
            items.add(new Item(l.want().name() + (l.want().pack() == null ? "" : ", " + l.want().pack()), p.store(),
                    p.title(), l.want().packs(), p.cost().minor(), p.link()));
            shops.add(p.store());
            cur = p.cost().currency();
            total = Math.addExact(total, p.cost().minor());
        }
        if (items.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, store == null || store.isBlank()
                    ? "No shop had anything on the list, so there is nothing to order. Check the prices again later"
                    : store + " has nothing on the list, so there is nothing to order there");
        }
        String where = shops.size() == 1 ? shops.iterator().next() : shops.size() + " shops";
        String ref = ref();
        String week = priced.saved() == null ? "this week" : priced.saved().weekLabel();
        Money amount = new Money(total, cur);
        PaymentView p = accounts.logPayment(me, new NewPayment(amount.toMajor().toPlainString(),
                "Groceries for " + week + " (demo order " + ref + ")", cut(where, 80), "GROCERIES", paidFromAccountId,
                null, null, null));
        UUID id = insertWithRef(me, ref, "GROCERIES", where, items, p.amount().minor(), p.amount().currency(),
                LocalDate.now(clock).plusDays(1), null, p);
        return view(me, id, left, p.warning());
    }

    // ---------------------------------------------------------------- the list, and Cancel

    public List<OrderView> recent(CurrentMember me) {
        requireParent(me);
        return db.sql("SELECT id FROM demo_order WHERE family_id = ? ORDER BY created_at DESC LIMIT 10")
                .param(me.familyId()).query(UUID.class).list().stream().map(id -> view(me, id, List.of(), null)).toList();
    }

    /** Cancels a demo order: its payment goes, and a home need goes back on the list. */
    @Transactional
    public OrderView cancel(CurrentMember me, UUID id) {
        requireParent(me);
        record Row(String status, UUID needId, UUID paymentId) {
        }
        Row r = db.sql("SELECT status, home_need_id, payment_id FROM demo_order WHERE id = ? AND family_id = ?")
                .params(id, me.familyId())
                .query((rs, n) -> new Row(rs.getString(1), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class)))
                .optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "That order isn't here"));
        if (!"PLACED".equals(r.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "That order is already cancelled");
        }
        db.sql("UPDATE demo_order SET status = 'CANCELLED' WHERE id = ?").param(id).update();
        if (r.needId() != null) {
            Integer bought = db.sql("SELECT count(*) FROM home_need WHERE id = ? AND status = 'BOUGHT'").param(r.needId())
                    .query(Integer.class).single();
            if (bought > 0) {
                needs.undoBought(me, r.needId());  // takes the payment back too
                return view(me, id, List.of(), null);
            }
        }
        if (r.paymentId() != null) {
            accounts.deletePayment(me, r.paymentId());
        }
        return view(me, id, List.of(), null);
    }

    // ---------------------------------------------------------------- helpers

    private UUID insert(CurrentMember me, String kind, String store, List<Item> items, long total, String cur,
                        LocalDate arrives, UUID needId, PaymentView p) {
        return insertWithRef(me, ref(), kind, store, items, total, cur, arrives, needId, p);
    }

    private UUID insertWithRef(CurrentMember me, String ref, String kind, String store, List<Item> items, long total,
                               String cur, LocalDate arrives, UUID needId, PaymentView p) {
        UUID id = UUID.randomUUID();
        try {
            db.sql("""
                    INSERT INTO demo_order (id, family_id, kind, order_ref, store, items, total_minor, currency, arrives_on,
                                            home_need_id, payment_id, paid_from, placed_by)
                    VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?)
                    """).params(id, me.familyId(), kind, ref, cut(store, 120), json.writeValueAsString(items), total, cur,
                    arrives, needId, p.id(), cut(p.paidFrom(), 120), me.memberId()).update();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return id;
    }

    private OrderView view(CurrentMember me, UUID id, List<String> left, String warning) {
        return db.sql("""
                SELECT kind, order_ref, store, items::text, total_minor, currency, status, arrives_on, paid_from,
                       home_need_id, payment_id, created_at
                FROM demo_order WHERE id = ? AND family_id = ?
                """).params(id, me.familyId()).query((rs, n) -> {
            String cur = rs.getString(6);
            List<Item> items;
            try {
                items = json.readValue(rs.getString(4), new TypeReference<>() {
                });
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
            List<ItemView> views = items.stream().map(i -> new ItemView(i.name(), i.store(), i.title(), i.packs(),
                    MoneyView.of(new Money(i.costMinor(), cur)), i.link())).toList();
            return new OrderView(id, rs.getString(1), rs.getString(2), rs.getString(3), views,
                    MoneyView.of(new Money(rs.getLong(5), cur)), rs.getString(7), rs.getObject(8, LocalDate.class),
                    rs.getString(9), rs.getObject(10, UUID.class), rs.getObject(11, UUID.class),
                    rs.getTimestamp(12).toInstant().atZone(ClockConfig.UAE).toOffsetDateTime(), List.copyOf(left),
                    DEMO_NOTE, warning);
        }).single();
    }

    private static String ref() {
        return "DEMO-" + (100000 + RANDOM.nextInt(900000));
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static void requireParent(CurrentMember me) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can place an order");
        }
    }
}
