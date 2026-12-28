package ae.familyfinance.core.meals;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.pricing.Candidate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Prices this week's grocery list in the shops. Pure: the searches are done before, so the tests can replay them.
 * <ul>
 *   <li>Each line is bought in whole packs ({@code packs}), so its cost at a shop is the shop's pack price × packs.</li>
 *   <li>A shop's price must look like the same pack: from half to two and a half times our saved price for it. Cheaper
 *       is usually a smaller pack or a wrong listing, dearer a bigger pack. A line with no saved price (one the parent
 *       typed in) keeps every price found.</li>
 *   <li>Delivery is left out of every line: a supermarket charges it once per order, not per item.</li>
 *   <li>The best price of each line is the cheapest shop for it. {@code shops} answers "if we buy it all in one
 *       place": per shop, how many lines it has and what those cost there, the shops with the most lines first.</li>
 *   <li>A line no shop had stays at the saved price, so the total is always the whole list.</li>
 * </ul>
 */
public final class GroceryShopEngine {

    /** At most this many shops are shown for "buy it all in one place". */
    static final int MAX_SHOPS = 3;

    private GroceryShopEngine() {
    }

    /** One line to price. {@code packPrice} is our saved price for one pack; null for a line the parent typed in. */
    public record Want(String key, String name, String pack, long packs, Money packPrice) {

        Money savedCost() {
            return packPrice == null ? null : packPrice.times(packs);
        }
    }

    /** The cheapest fitting offer for a line: the shop's pack price, and × packs. */
    public record Pick(String store, String title, Money packPrice, Money cost, String link, Candidate.Source source,
                       Instant checkedAt) {
    }

    /**
     * {@code best} null: no shop had it (or nothing was searched); {@code cost} is then the saved cost.
     * {@code atShops}: the cheapest fitting pack at each shop that has it, by {@link #shopKey}.
     */
    public record Line(Want want, Pick best, Money cost, Money savedCost, Map<String, Pick> atShops) {

        /** This line at one shop, or null when that shop doesn't have it. */
        public Pick at(String store) {
            return atShops.get(shopKey(store));
        }
    }

    /** A shop that has {@code lines} of the list, for {@code total} (those lines only); {@code missing} it doesn't have. */
    public record Shop(String store, int lines, int missing, Money total) {
    }

    /**
     * @param total      every line at its best shop price, or the saved price where no shop had it
     * @param savedTotal the lines with a saved price, at our saved prices
     * @param found      how many lines a shop had
     * @param unpriced   lines with neither a shop price nor a saved one (typed in, and not found)
     */
    public record Result(List<Line> lines, Money total, Money savedTotal, int found, int unpriced, List<Shop> shops) {
    }

    public static Result price(List<Want> wants, Map<String, List<Candidate>> offers, String currency) {
        List<Line> lines = new ArrayList<>();
        Map<String, Money> shopTotal = new LinkedHashMap<>();
        Map<String, Integer> shopLines = new LinkedHashMap<>();
        Map<String, String> shopName = new LinkedHashMap<>();
        Money total = Money.zero(currency);
        Money saved = Money.zero(currency);
        int found = 0;
        int unpriced = 0;
        for (Want w : wants) {
            List<Candidate> fitting = offers.getOrDefault(w.key(), List.of()).stream()
                    .filter(c -> c.price().currency().equals(currency))
                    .filter(c -> samePack(w, c))
                    .toList();
            // The cheapest pack each shop has for this line
            Map<String, Candidate> perShop = new LinkedHashMap<>();
            for (Candidate c : fitting) {
                perShop.merge(shopKey(c.store()), c, (a, b) -> a.price().compareTo(b.price()) <= 0 ? a : b);
            }
            Candidate cheapest = perShop.values().stream()
                    .min(Comparator.comparingLong((Candidate c) -> c.price().minor()).thenComparing(c -> shopKey(c.store())))
                    .orElse(null);
            Map<String, Pick> atShops = new LinkedHashMap<>();
            for (Map.Entry<String, Candidate> e : perShop.entrySet()) {
                Candidate c = e.getValue();
                atShops.put(e.getKey(), new Pick(c.store(), c.title(), c.price(), c.price().times(w.packs()), c.link(),
                        c.source(), c.checkedAt()));
                shopName.putIfAbsent(e.getKey(), e.getValue().store());
                shopLines.merge(e.getKey(), 1, Integer::sum);
                shopTotal.merge(e.getKey(), e.getValue().price().times(w.packs()), Money::plus);
            }
            Money savedCost = w.savedCost();
            if (savedCost != null) {
                saved = saved.plus(savedCost);
            }
            Pick pick = null;
            Money cost = savedCost;
            if (cheapest != null) {
                found++;
                cost = cheapest.price().times(w.packs());
                pick = new Pick(cheapest.store(), cheapest.title(), cheapest.price(), cost, cheapest.link(),
                        cheapest.source(), cheapest.checkedAt());
            }
            if (cost == null) {
                unpriced++;
            } else {
                total = total.plus(cost);
            }
            lines.add(new Line(w, pick, cost, savedCost, Map.copyOf(atShops)));
        }
        int count = wants.size();
        List<Shop> shops = shopLines.entrySet().stream()
                .map(e -> new Shop(shopName.get(e.getKey()), e.getValue(), count - e.getValue(), shopTotal.get(e.getKey())))
                .sorted(Comparator.comparingInt(Shop::lines).reversed()
                        .thenComparingLong(s -> s.total().minor())
                        .thenComparing(s -> shopKey(s.store())))
                .limit(MAX_SHOPS)
                .toList();
        return new Result(List.copyOf(lines), total, saved, found, unpriced, shops);
    }

    /** From half to two and a half times our saved pack price; anything when there is no saved price. */
    static boolean samePack(Want w, Candidate c) {
        if (!c.price().isPositive()) {
            return false;
        }
        if (w.packPrice() == null) {
            return true;
        }
        long p = c.price().minor();
        long saved = w.packPrice().minor();
        return p * 2 >= saved && p * 2 <= saved * 5;
    }

    public static String shopKey(String store) {
        return store == null ? "" : store.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }
}
