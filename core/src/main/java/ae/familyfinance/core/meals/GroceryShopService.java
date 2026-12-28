package ae.familyfinance.core.meals;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.common.ClockConfig;
import ae.familyfinance.core.meals.GroceryShopEngine.Line;
import ae.familyfinance.core.meals.GroceryShopEngine.Result;
import ae.familyfinance.core.meals.GroceryShopEngine.Shop;
import ae.familyfinance.core.meals.GroceryShopEngine.Want;
import ae.familyfinance.core.meals.MealEngine.FoodMoney;
import ae.familyfinance.core.meals.MealsService.LineView;
import ae.familyfinance.core.meals.MealsService.Saved;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.pricing.Candidate;
import ae.familyfinance.core.pricing.Candidate.Source;
import ae.familyfinance.core.pricing.PriceEngine;
import ae.familyfinance.core.pricing.PricingService;
import ae.familyfinance.core.pricing.PricingService.Found;
import ae.familyfinance.core.pricing.PurchaseIntent;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * "Where do we buy this week's groceries?" (POST /api/meals/shop). The lines are the saved week's shopping list, plus
 * up to {@link #MAX_EXTRAS} things a parent types in (washing powder, nappies). Each line is one search (no re-check,
 * see {@link PricingService#searchOnly}), and a search younger than a week is reused, because supermarket prices move
 * slowly and every live search is paid. The {@link GroceryShopEngine} picks the cheapest shop per line and says what
 * the list costs in one place. Buying stays the parent's: the app links the shop's page, then records the one
 * groceries payment they made.
 */
@Service
public class GroceryShopService {

    static final int MAX_EXTRAS = 10;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("HH:mm 'on' d MMM", Locale.ENGLISH);

    public record ShopLineView(String key, String name, String pack, long packs, boolean typed, MoneyView savedCost,
                               MoneyView cost, String store, String title, MoneyView packPrice, String link,
                               Source source) {
    }

    public record ShopView(String store, int lines, int missing, MoneyView total) {
    }

    /**
     * @param fromPlan    the lines come from a saved week of dinners (false: only what was typed in)
     * @param total       the whole list at the best shop price of each line, saved prices where no shop had it
     * @param groceryLeft the groceries budget left this month (null with no budget)
     * @param source      LIVE when any line was searched just now, CACHE when all came from earlier searches,
     *                    SEEDED when no shop price was found (our saved prices only)
     */
    public record GroceryPrices(String weekLabel, boolean fromPlan, List<ShopLineView> lines, MoneyView total,
                                MoneyView savedTotal, int found, int unpriced, List<ShopView> shops,
                                MoneyView groceryWeek, MoneyView groceryLeft, Source source, OffsetDateTime checkedAt,
                                LocalDate pricesFrom, List<String> facts) {
    }

    private final MealsService meals;
    private final MealCatalogue catalogue;
    private final PricingService pricing;
    private final Clock clock;
    private final Duration cacheFor;
    private final int maxLines;
    private final ExecutorService pool = Executors.newFixedThreadPool(6, r -> {
        Thread t = new Thread(r, "grocery-prices");
        t.setDaemon(true);
        return t;
    });

    public GroceryShopService(MealsService meals, MealCatalogue catalogue, PricingService pricing, Clock clock,
                              @Value("${app.pricing.grocery-cache-for:7d}") Duration cacheFor,
                              @Value("${app.pricing.grocery-max-lines:30}") int maxLines) {
        this.meals = meals;
        this.catalogue = catalogue;
        this.pricing = pricing;
        this.clock = clock;
        this.cacheFor = cacheFor;
        this.maxLines = Math.max(1, maxLines);
    }

    @PreDestroy
    void stop() {
        pool.shutdownNow();
    }

    /** The list priced, before it is turned into what the screen shows: for a demo order made from it. */
    public record Priced(Saved saved, Result result, Source source, Instant at, Money week, Money left) {
    }

    public GroceryPrices prices(CurrentMember me, List<String> extras) {
        Priced p = priced(me, extras);
        Result r = p.result();
        Saved saved = p.saved();
        List<ShopLineView> lines = r.lines().stream().map(GroceryShopService::view).toList();
        List<ShopView> shops = r.shops().stream()
                .map(s -> new ShopView(s.store(), s.lines(), s.missing(), MoneyView.of(s.total()))).toList();
        String label = saved == null ? null : saved.weekLabel();
        return new GroceryPrices(label, saved != null, lines, MoneyView.of(r.total()), MoneyView.of(r.savedTotal()),
                r.found(), r.unpriced(), shops, p.week() == null ? null : MoneyView.of(p.week()),
                p.left() == null ? null : MoneyView.of(p.left()), p.source(), p.at().atZone(ClockConfig.UAE).toOffsetDateTime(),
                catalogue.checkedOn(), facts(r, p.source(), p.at(), p.week(), p.left()));
    }

    public Priced priced(CurrentMember me, List<String> extras) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can shop for the family's groceries");
        }
        Saved saved = meals.saved(me);
        List<Want> wants = new ArrayList<>();
        Map<String, String> searchFor = new HashMap<>();
        if (saved != null && saved.plan() != null) {
            for (LineView l : saved.plan().list()) {
                if (l.packs() <= 0 || l.cost() == null) {
                    continue;
                }
                String cur = l.cost().currency();
                wants.add(new Want(l.key(), l.name(), l.pack(), l.packs(), new Money(l.cost().minor() / l.packs(), cur)));
                searchFor.put(l.key(), l.name() + " " + l.pack());
            }
        }
        LinkedHashSet<String> typed = new LinkedHashSet<>();
        if (extras != null) {
            extras.stream().filter(e -> e != null && !e.isBlank()).map(e -> e.trim().replaceAll("\\s+", " "))
                    .forEach(typed::add);
        }
        if (typed.size() > MAX_EXTRAS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Add up to " + MAX_EXTRAS + " more things at a time");
        }
        int i = 0;
        for (String t : typed) {
            String key = "extra-" + (++i);
            wants.add(new Want(key, t, null, 1, null));
            searchFor.put(key, t);
        }
        if (wants.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "There is no shopping list yet. Save this week's dinners, or type what you need");
        }
        if (wants.size() > maxLines) {
            wants = new ArrayList<>(wants.subList(0, maxLines));
        }

        // One search per line, a few at a time, so a long list doesn't take a minute
        Map<String, CompletableFuture<Optional<Found>>> running = new HashMap<>();
        for (Want w : wants) {
            String q = searchFor.get(w.key());
            running.put(w.key(), CompletableFuture.supplyAsync(() -> pricing.searchOnly(q, cacheFor), pool));
        }
        Map<String, List<Candidate>> offers = new HashMap<>();
        boolean anyLive = false;
        Instant oldest = null;
        for (Want w : wants) {
            Optional<Found> f;
            try {
                f = running.get(w.key()).get(20, TimeUnit.SECONDS);
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                f = Optional.empty();
            }
            if (f.isEmpty()) {
                continue;
            }
            // Only listings that are the thing itself (no cases, no "for ..."), as for any price search
            List<Candidate> fit = PriceEngine.rank(PurchaseIntent.of(w.name()), f.get().candidates(), null, null).offers();
            offers.put(w.key(), fit);
            if (!fit.isEmpty()) {
                anyLive |= f.get().source() == Source.LIVE;
                oldest = oldest == null || f.get().at().isBefore(oldest) ? f.get().at() : oldest;
            }
        }

        String cur = wants.stream().filter(w -> w.packPrice() != null).map(w -> w.packPrice().currency()).findFirst()
                .orElse(Money.AED);
        Result r = GroceryShopEngine.price(wants, offers, cur);
        FoodMoney money = meals.money(me.familyId(), cur);
        Money week = money.groceryLimit().isPositive() ? MealEngine.groceryWeek(money.groceryLimit()) : null;
        Money left = money.groceryLimit().isPositive() ? money.groceryLimit().minus(money.grocerySpent()) : null;
        Source source = r.found() == 0 ? Source.SEEDED : anyLive ? Source.LIVE : Source.CACHE;
        Instant at = oldest == null ? catalogue.checkedOn().atStartOfDay(ClockConfig.UAE).toInstant() : oldest;
        return new Priced(saved, r, source, at, week, left);
    }

    private static ShopLineView view(Line l) {
        Want w = l.want();
        var b = l.best();
        return new ShopLineView(w.key(), w.name(), w.pack(), w.packs(), w.packPrice() == null,
                l.savedCost() == null ? null : MoneyView.of(l.savedCost()), l.cost() == null ? null : MoneyView.of(l.cost()),
                b == null ? null : b.store(), b == null ? null : b.title(), b == null ? null : MoneyView.of(b.packPrice()),
                b == null ? null : b.link(), b == null ? null : b.source());
    }

    private List<String> facts(Result r, Source source, Instant at, Money week, Money left) {
        List<String> facts = new ArrayList<>();
        int n = r.lines().size();
        String when = at.atZone(ClockConfig.UAE).format(WHEN);
        if (r.found() == 0) {
            facts.add("I couldn't find shop prices for the list just now, so these are our saved prices, not live ones.");
        } else {
            facts.add("I found " + r.found() + " of " + n + (n == 1 ? " item" : " items") + " in the shops ("
                      + (source == Source.LIVE ? "live prices, checked at " : "prices checked at ") + when + ").");
            facts.add("At the cheapest shop for each item the list comes to " + r.total().toDisplay()
                      + (r.savedTotal().isPositive() ? "; our saved prices say " + r.savedTotal().toDisplay() + "." : "."));
        }
        if (!r.shops().isEmpty()) {
            Shop s = r.shops().get(0);
            facts.add("All in one place: " + s.store() + " has " + s.lines() + " of " + n + " for " + s.total().toDisplay()
                      + (s.missing() == 0 ? "." : ", without the other " + s.missing() + "."));
        }
        if (r.unpriced() > 0) {
            facts.add(r.unpriced() + (r.unpriced() == 1 ? " thing you typed wasn't" : " things you typed weren't")
                      + " found, so the total leaves " + (r.unpriced() == 1 ? "it" : "them") + " out.");
        }
        if (left != null) {
            facts.add((left.isNegative() ? "The groceries budget is already " + left.negate().toDisplay() + " over this month"
                    : "Groceries budget left this month: " + left.toDisplay())
                      + (week == null ? "." : ", about " + week.toDisplay() + " a week."));
        }
        facts.add("Delivery isn't included: each shop charges it once per order.");
        return facts;
    }
}
