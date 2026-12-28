package ae.familyfinance.core.meals;

import ae.familyfinance.core.meals.GroceryShopEngine.Result;
import ae.familyfinance.core.meals.GroceryShopEngine.Want;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.pricing.Candidate;
import ae.familyfinance.core.pricing.Candidate.Source;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GroceryShopEngineTest {

    static final Instant AT = Instant.parse("2026-12-28T10:00:00Z");

    static Candidate offer(String store, String title, long fils) {
        return new Candidate(store, title, Money.aed(fils), null, Money.aed(0), "https://shop/" + store, null, Source.LIVE, AT, false);
    }

    @Test
    void picksTheCheapestShopPerLineTimesThePacksAndSaysWhatOneShopCosts() {
        Want rice = new Want("rice", "Basmati rice", "2 kg bag", 1, Money.aed(22_00));
        Want onions = new Want("onions", "Onions", "1 kg bag", 2, Money.aed(4_00));
        Want eggs = new Want("eggs", "Eggs", "tray of 30", 1, Money.aed(21_00));
        Map<String, List<Candidate>> offers = Map.of(
                "rice", List.of(offer("Carrefour", "Basmati rice 2kg", 24_00), offer("Lulu", "Basmati rice 2kg", 20_50),
                        // a 10 kg sack and a 250 g sample are not the same pack
                        offer("noon", "Basmati rice 10kg", 89_00), offer("noon", "Basmati rice 250g", 5_00)),
                "onions", List.of(offer("Carrefour", "Onions 1kg", 3_50), offer("Lulu", "Onions 1 kg", 3_75)));

        Result r = GroceryShopEngine.price(List.of(rice, onions, eggs), offers, Money.AED);

        assertThat(r.lines().get(0).best().store()).isEqualTo("Lulu");
        assertThat(r.lines().get(0).cost()).isEqualTo(Money.aed(20_50));
        assertThat(r.lines().get(1).best().store()).isEqualTo("Carrefour");
        assertThat(r.lines().get(1).cost()).isEqualTo(Money.aed(7_00));
        // No shop had eggs: the saved price stays, so the total is the whole list
        assertThat(r.lines().get(2).best()).isNull();
        assertThat(r.lines().get(2).cost()).isEqualTo(Money.aed(21_00));
        assertThat(r.total()).isEqualTo(Money.aed(48_50));
        assertThat(r.savedTotal()).isEqualTo(Money.aed(51_00));
        assertThat(r.found()).isEqualTo(2);

        // Both have 2 of the 3 lines, so the cheaper of the two comes first; noon's packs didn't fit
        assertThat(r.shops()).extracting(GroceryShopEngine.Shop::store).containsExactly("Lulu", "Carrefour");
        assertThat(r.shops().get(0).total()).isEqualTo(Money.aed(28_00));
        assertThat(r.shops().get(0).missing()).isEqualTo(1);
        assertThat(r.shops().get(1).total()).isEqualTo(Money.aed(31_00));
    }

    @Test
    void aLineTypedInKeepsAnyPriceAndIsLeftOutOfTheTotalWhenNotFound() {
        Want powder = new Want("extra-1", "Washing powder", null, 1, null);
        Want nappies = new Want("extra-2", "Nappies size 4", null, 1, null);
        Result r = GroceryShopEngine.price(List.of(powder, nappies),
                Map.of("extra-1", List.of(offer("Lulu", "Persil washing powder", 29_00))), Money.AED);

        assertThat(r.total()).isEqualTo(Money.aed(29_00));
        assertThat(r.unpriced()).isEqualTo(1);
        assertThat(r.lines().get(1).cost()).isNull();
    }
}
