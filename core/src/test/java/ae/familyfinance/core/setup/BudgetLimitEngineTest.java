package ae.familyfinance.core.setup;

import ae.familyfinance.core.money.Money;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BudgetLimitEngineTest {

    private static Money aed(long whole) {
        return Money.aed(whole * 100);
    }

    @Test
    void budgets_inside_what_is_left_after_the_bills_fit() {
        var c = BudgetLimitEngine.check(aed(20_000), aed(12_000), aed(4_000), aed(2_000));
        assertThat(c.fits()).isTrue();
        assertThat(c.blocked()).isFalse();
        assertThat(c.over().minor()).isZero();
        assertThat(c.message()).contains("AED 6,000").contains("AED 8,000");
    }

    @Test
    void exactly_what_is_left_still_fits() {
        assertThat(BudgetLimitEngine.check(aed(10_000), aed(6_000), aed(3_000), aed(1_000)).fits()).isTrue();
    }

    @Test
    void too_much_with_fun_in_it_is_refused_and_says_by_how_much() {
        var c = BudgetLimitEngine.check(aed(20_000), aed(15_000), aed(3_500), aed(2_500));
        assertThat(c.blocked()).isTrue();
        assertThat(c.over().minor()).isEqualTo(100_000);
        assertThat(c.message()).contains("AED 6,000").contains("AED 1,000 more than the AED 5,000 left");
    }

    @Test
    void when_groceries_and_transport_take_everything_the_fun_must_go() {
        var c = BudgetLimitEngine.check(aed(10_000), aed(8_000), aed(2_500), aed(300));
        assertThat(c.blocked()).isTrue();
        assertThat(c.message()).contains("Groceries and transport already take all of the AED 2,000");
    }

    @Test
    void bills_above_the_income_still_let_a_family_set_groceries() {
        var c = BudgetLimitEngine.check(aed(10_000), aed(11_000), aed(2_000), Money.aed(0));
        assertThat(c.blocked()).isFalse();
        assertThat(c.fits()).isFalse();
        assertThat(c.over().minor()).isEqualTo(300_000);
        assertThat(c.message()).startsWith("Saved, but").contains("check the income and bills");
    }

    @Test
    void bills_above_the_income_refuse_fun_budgets() {
        var c = BudgetLimitEngine.check(aed(10_000), aed(11_000), aed(2_000), aed(400));
        assertThat(c.blocked()).isTrue();
        assertThat(c.message()).contains("The bills take all of the income");
    }
}
