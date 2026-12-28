package ae.familyfinance.core.homeneeds;

import ae.familyfinance.core.homeneeds.HomeNeedsEngine.Fit;
import ae.familyfinance.core.homeneeds.HomeNeedsEngine.Need;
import ae.familyfinance.core.homeneeds.HomeNeedsEngine.Result;
import ae.familyfinance.core.money.Money;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class HomeNeedsEngineTest {

    static Need need(long aed) {
        return new Need(UUID.randomUUID(), Money.aed(aed * 100));
    }

    @Test
    void takesNeedsInTheParentsOrderAndLetsASmallOneGoAheadOfABigOne() {
        Need vacuum = need(450);
        Need sheets = need(180);
        Need tv = need(2000);
        Need filters = need(120);
        Result r = HomeNeedsEngine.check(List.of(vacuum, sheets, tv, filters), Money.aed(1000_00));

        assertThat(r.needs()).extracting(HomeNeedsEngine.Checked::fit)
                .containsExactly(Fit.FITS, Fit.FITS, Fit.WAIT, Fit.FITS);
        assertThat(r.fitCount()).isEqualTo(3);
        assertThat(r.fitTotal()).isEqualTo(Money.aed(750_00));
        assertThat(r.freeLeft()).isEqualTo(Money.aed(250_00));
        assertThat(r.needs().get(1).freeAfter()).isEqualTo(Money.aed(370_00));
        assertThat(r.needs().get(2).freeAfter()).isNull();
    }

    @Test
    void leavingLessThanATenthIsTightAndNoPriceCantBeChecked() {
        Need big = need(950);
        Need unknown = new Need(UUID.randomUUID(), null);
        Result r = HomeNeedsEngine.check(List.of(unknown, big), Money.aed(1000_00));

        assertThat(r.needs()).extracting(HomeNeedsEngine.Checked::fit).containsExactly(Fit.NO_PRICE, Fit.TIGHT);
        assertThat(r.fitCount()).isEqualTo(1);
    }

    @Test
    void nothingFreeMeansEverythingWaits() {
        Result r = HomeNeedsEngine.check(List.of(need(10), need(20)), Money.aed(-50_00));

        assertThat(r.needs()).extracting(HomeNeedsEngine.Checked::fit).containsExactly(Fit.WAIT, Fit.WAIT);
        assertThat(r.fitCount()).isZero();
        assertThat(r.fitTotal()).isEqualTo(Money.aed(0));
    }
}
