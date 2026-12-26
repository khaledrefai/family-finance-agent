package ae.familyfinance.core.tax;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.plan.CashflowEngine.Arrived;
import ae.familyfinance.core.plan.CashflowEngine.Dated;
import ae.familyfinance.core.plan.CashflowEngine.IncomeFact;
import ae.familyfinance.core.plan.Frequency;
import ae.familyfinance.core.plan.IncomeKind;
import ae.familyfinance.core.tax.TaxEngine.Pot;
import ae.familyfinance.core.tax.TaxEngine.TaxedIncome;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TaxEngineTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 3, 10);
    private static final UUID FREELANCE = UUID.randomUUID();

    private static long aed(long major) {
        return major * 100;
    }

    /** AED 10,000 freelance pay on the 25th, 20% kept since 1 January. */
    private static TaxedIncome freelance() {
        return new TaxedIncome(new IncomeFact(FREELANCE, "Design work", IncomeKind.FIXED, aed(10_000), Frequency.MONTHLY,
                LocalDate.of(2027, 3, 25), null, List.of()), 20, LocalDate.of(2027, 1, 1));
    }

    @Test
    void each_pay_day_since_the_start_adds_its_share_and_the_pot_counts_on_to_the_due_date() {
        Pot p = TaxEngine.pot(List.of(freelance()), List.of(), Set.of(), TODAY, "AED", LocalDate.of(2027, 7, 31));

        // 25 Jan and 25 Feb have come: 2 × AED 2,000
        assertThat(p.kept()).isEqualTo(Money.aed(aed(4_000)));
        assertThat(p.left()).isEqualTo(Money.aed(aed(4_000)));
        assertThat(p.heldInAccounts()).isEqualTo(Money.aed(aed(4_000)));
        assertThat(p.monthly()).isEqualTo(Money.aed(aed(2_000)));
        // 25 Mar, Apr, May, Jun, Jul still to come before 31 July
        assertThat(p.byDue()).isEqualTo(Money.aed(aed(14_000)));
        assertThat(p.recent()).hasSize(2);
        assertThat(p.recent().get(0).on()).isEqualTo(LocalDate.of(2027, 2, 25));
    }

    @Test
    void tax_paid_comes_out_of_the_pot_and_it_never_goes_below_zero() {
        Pot p = TaxEngine.pot(List.of(freelance()), List.of(new Dated(LocalDate.of(2027, 3, 1), aed(1_500), null)),
                Set.of(), TODAY, "AED", null);
        assertThat(p.paid()).isEqualTo(Money.aed(aed(1_500)));
        assertThat(p.left()).isEqualTo(Money.aed(aed(2_500)));
        assertThat(p.byDue()).isEqualTo(p.left());

        Pot over = TaxEngine.pot(List.of(freelance()), List.of(new Dated(LocalDate.of(2027, 3, 1), aed(9_000), null)),
                Set.of(), TODAY, "AED", null);
        assertThat(over.left()).isEqualTo(Money.aed(0));
        assertThat(over.heldInAccounts()).isEqualTo(Money.aed(0));
    }

    @Test
    void a_payment_from_before_the_pot_started_does_not_count() {
        Pot p = TaxEngine.pot(List.of(freelance()), List.of(new Dated(LocalDate.of(2026, 12, 1), aed(1_500), null)),
                Set.of(), TODAY, "AED", null);
        assertThat(p.paid()).isEqualTo(Money.aed(0));
    }

    @Test
    void pay_not_in_the_balance_yet_is_in_the_pot_but_not_taken_off_the_accounts() {
        Pot p = TaxEngine.pot(List.of(freelance()), List.of(), Set.of(new Arrived(FREELANCE, LocalDate.of(2027, 2, 25))),
                TODAY, "AED", null);
        assertThat(p.kept()).isEqualTo(Money.aed(aed(4_000)));
        assertThat(p.heldInAccounts()).isEqualTo(Money.aed(aed(2_000)));
        assertThat(p.recent().get(0).inBalance()).isFalse();
    }

    @Test
    void commission_counts_what_was_recorded_as_paid() {
        IncomeFact sales = new IncomeFact(UUID.randomUUID(), "Sales", IncomeKind.VARIABLE, aed(8_000), Frequency.MONTHLY,
                LocalDate.of(2027, 3, 28), null, List.of(
                new Dated(LocalDate.of(2026, 12, 28), aed(9_000), null),
                new Dated(LocalDate.of(2027, 1, 28), aed(6_000), null),
                new Dated(LocalDate.of(2027, 2, 28), aed(7_000), null)));
        Pot p = TaxEngine.pot(List.of(new TaxedIncome(sales, 25, LocalDate.of(2027, 1, 1))), List.of(), Set.of(),
                TODAY, "AED", null);
        assertThat(p.kept()).isEqualTo(Money.aed(aed(3_250))); // (6,000 + 7,000) × 25%
        // A usual month is the plan's careful base, (9,000 + 6,000 + 7,000) ÷ 3 = AED 7,333, and 25% of it
        assertThat(p.monthly()).isEqualTo(Money.aed(183_325));
    }

    @Test
    void a_one_off_counts_once_on_its_day() {
        IncomeFact bonus = new IncomeFact(UUID.randomUUID(), "Project fee", IncomeKind.ONE_OFF, aed(5_000), Frequency.ONCE,
                LocalDate.of(2027, 2, 2), null, List.of());
        Pot p = TaxEngine.pot(List.of(new TaxedIncome(bonus, 10, LocalDate.of(2027, 1, 1))), List.of(), Set.of(),
                TODAY, "AED", LocalDate.of(2027, 9, 30));
        assertThat(p.kept()).isEqualTo(Money.aed(aed(500)));
        assertThat(p.monthly()).isEqualTo(Money.aed(0));
        assertThat(p.byDue()).isEqualTo(Money.aed(aed(500)));
    }

    @Test
    void the_share_and_what_is_left_always_add_up_to_the_pay() {
        Money pay = Money.aed(123_457);
        assertThat(TaxEngine.share(pay, 33)).isEqualTo(Money.aed(40_741)); // 1,234.57 × 33% = 407.4081, half up
        assertThat(TaxEngine.afterTax(pay, 33).plus(TaxEngine.share(pay, 33))).isEqualTo(pay);
    }

    @Test
    void weekly_pay_days_before_the_next_one_are_found() {
        IncomeFact weekly = new IncomeFact(UUID.randomUUID(), "Shifts", IncomeKind.FIXED, aed(1_000), Frequency.WEEKLY,
                LocalDate.of(2027, 3, 12), null, List.of());
        assertThat(TaxEngine.payDays(weekly, LocalDate.of(2027, 2, 20), TODAY))
                .containsExactly(LocalDate.of(2027, 2, 26), LocalDate.of(2027, 3, 5));
    }

    @Test
    void each_country_has_its_next_due_date() {
        LocalDate today = LocalDate.of(2026, 12, 26);
        assertThat(TaxRules.nextDue(TaxRules.forCountry("US"), today)).isEqualTo(LocalDate.of(2027, 1, 15));
        assertThat(TaxRules.nextDue(TaxRules.forCountry("GB"), today)).isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(TaxRules.nextDue(TaxRules.forCountry("CA"), today)).isEqualTo(LocalDate.of(2027, 3, 15));
        assertThat(TaxRules.nextDue(TaxRules.forCountry("ae"), today)).isEqualTo(LocalDate.of(2027, 9, 30));
        assertThat(TaxRules.forCountry("AE").noPersonalTax()).isTrue();
        TaxRules.Rule other = TaxRules.forCountry("DE");
        assertThat(other.known()).isFalse();
        assertThat(TaxRules.nextDue(other, today)).isNull();
    }
}
