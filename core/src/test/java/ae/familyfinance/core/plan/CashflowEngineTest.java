package ae.familyfinance.core.plan;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.plan.CashflowEngine.BudgetFact;
import ae.familyfinance.core.plan.CashflowEngine.CardDue;
import ae.familyfinance.core.plan.CashflowEngine.CommitmentFact;
import ae.familyfinance.core.plan.CashflowEngine.Dated;
import ae.familyfinance.core.plan.CashflowEngine.Facts;
import ae.familyfinance.core.plan.CashflowEngine.GoalFact;
import ae.familyfinance.core.plan.CashflowEngine.IncomeFact;
import ae.familyfinance.core.plan.CashflowEngine.Projection;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CashflowEngineTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 25);
    private static final UUID CARD = UUID.randomUUID();

    private static IncomeFact salary(long minor, LocalDate next) {
        return new IncomeFact(UUID.randomUUID(), "Salary", IncomeKind.FIXED, minor, Frequency.MONTHLY, next, null, List.of());
    }

    private static CommitmentFact monthly(String name, long minor, LocalDate next) {
        return new CommitmentFact(UUID.randomUUID(), name, CommitmentKind.UTILITY, minor, Frequency.MONTHLY, next, null,
                null, 0, false, List.of());
    }

    private static CommitmentFact cheques(String name, long reserved, LocalDate... dates) {
        List<Dated> list = java.util.Arrays.stream(dates).map(d -> new Dated(d, 3_000_000, null)).toList();
        return new CommitmentFact(UUID.randomUUID(), name, CommitmentKind.RENT, 3_000_000, Frequency.CUSTOM, dates[0], null,
                null, reserved, false, list);
    }

    private static CashflowEngine engine(List<IncomeFact> incomes, List<CommitmentFact> commitments, long spendable,
                                         List<CardDue> cards, List<GoalFact> goals) {
        return new CashflowEngine(new Facts(TODAY, "AED", incomes, commitments,
                List.of(new BudgetFact("Groceries", false, 300_000)), goals, spendable, cards));
    }

    @Test
    void cautious_base_is_the_average_of_the_three_lowest_of_six_months() {
        List<Dated> receipts = List.of(
                new Dated(LocalDate.of(2026, 4, 25), 680_000, null), new Dated(LocalDate.of(2026, 5, 25), 1_120_000, null),
                new Dated(LocalDate.of(2026, 6, 25), 650_000, null), new Dated(LocalDate.of(2026, 7, 25), 740_000, null),
                new Dated(LocalDate.of(2026, 8, 25), 620_000, null), new Dated(LocalDate.of(2026, 9, 25), 980_000, null),
                new Dated(LocalDate.of(2026, 10, 3), 50_000, null));    // this month is not full yet: left out
        // (6,200 + 6,500 + 6,800) / 3 = 6,500
        assertThat(CashflowEngine.cautiousBase(receipts, TODAY, "AED")).isEqualTo(Money.aed(650_000));
    }

    @Test
    void cautious_base_rounds_down_to_a_whole_dirham() {
        List<Dated> receipts = List.of(new Dated(LocalDate.of(2026, 7, 1), 100_000, null),
                new Dated(LocalDate.of(2026, 8, 1), 100_000, null), new Dated(LocalDate.of(2026, 9, 1), 100_100, null));
        assertThat(CashflowEngine.cautiousBase(receipts, TODAY, "AED")).isEqualTo(Money.aed(100_000));
    }

    @Test
    void free_cash_is_income_minus_commitments_reserves_and_everyday() {
        CashflowEngine e = engine(List.of(salary(2_800_000, LocalDate.of(2026, 10, 28))),
                List.of(monthly("DEWA", 90_000, LocalDate.of(2026, 10, 26))), 0, List.of(), List.of());
        assertThat(e.plannedIncome()).isEqualTo(Money.aed(2_800_000));
        assertThat(e.commitmentsDue()).isEqualTo(Money.aed(90_000));
        assertThat(e.free(0)).isEqualTo(Money.aed(2_800_000 - 90_000 - 300_000));
    }

    @Test
    void lumpy_rent_gets_a_monthly_reserve_of_a_twelfth() {
        CashflowEngine e = engine(List.of(salary(2_800_000, LocalDate.of(2026, 10, 28))),
                List.of(cheques("Rent", 3_000_000, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 4, 2),
                        LocalDate.of(2027, 7, 2), LocalDate.of(2027, 10, 1))), 0, List.of(), List.of());
        // 4 cheques of 30,000 in the next 12 months = 120,000 / 12
        assertThat(e.commitmentsDue()).isEqualTo(Money.aed(1_000_000));
        assertThat(e.summary().months()).noneMatch(m -> m.tight());
    }

    @Test
    void a_reserve_that_cannot_fill_in_time_charges_the_gap_to_the_last_pay_month_before_it() {
        // One cheque in 2 months with nothing put aside: the reserve is 30,000 / 12 = 2,500 a month,
        // so by 1 Dec only 2 pay days have added 5,000 and the other 25,000 comes out of November.
        CashflowEngine e = engine(List.of(salary(2_800_000, LocalDate.of(2026, 10, 28))),
                List.of(cheques("Rent", 0, LocalDate.of(2026, 12, 1))), 0, List.of(), List.of());
        var summary = e.summary();
        assertThat(summary.months().get(1).reserveShortfall().minor()).isEqualTo(2_500_000);
        assertThat(summary.months().get(1).tight()).isTrue();
        assertThat(summary.upcoming()).anyMatch(u -> u.state() == Cashflow.State.SHORT && u.shortBy().minor() == 2_500_000);
    }

    @Test
    void a_reserve_gap_due_before_the_next_pay_day_is_not_free_to_spend_now() {
        // Paid on the 21st, today is the 25th: nothing more is set aside before the cheque on 8 Nov. The reserve has
        // 20,000 of 30,000, so the other 10,000 must come from the money in hand, although a smaller income comes first.
        IncomeFact commission = new IncomeFact(UUID.randomUUID(), "Commission", IncomeKind.VARIABLE, 0, Frequency.MONTHLY,
                LocalDate.of(2026, 10, 27), 670_000L, List.of());
        CashflowEngine e = engine(List.of(salary(2_800_000, LocalDate.of(2026, 11, 21)), commission),
                List.of(cheques("Rent", 2_000_000, LocalDate.of(2026, 11, 8))), 1_230_000, List.of(), List.of());
        Cashflow.UntilNextIncome until = e.summary().untilNextIncome();
        assertThat(until.nextIncomeOn()).isEqualTo(LocalDate.of(2026, 10, 27));
        // 12,300 now − 1 day of everyday (100) − the 10,000 gap
        assertThat(until.free().minor()).isEqualTo(1_230_000 - 10_000 - 1_000_000);
        assertThat(until.why()).anyMatch(l -> l.label().startsWith("Kept for Rent on 8 Nov") && l.amount().minor() == -1_000_000);
    }

    @Test
    void a_reserve_gap_due_after_the_next_pay_day_is_left_to_that_pay() {
        CashflowEngine e = engine(List.of(salary(2_800_000, LocalDate.of(2026, 11, 14))),
                List.of(cheques("Rent", 0, LocalDate.of(2026, 12, 1))), 1_230_000, List.of(), List.of());
        Cashflow.UntilNextIncome until = e.summary().untilNextIncome();
        assertThat(until.why()).noneMatch(l -> l.label().startsWith("Kept for"));
        assertThat(until.free().minor()).isEqualTo(1_230_000 - 190_000);
    }

    @Test
    void free_on_a_date_counts_cash_now_bills_cards_and_everyday_spending() {
        CashflowEngine e = engine(List.of(salary(2_800_000, LocalDate.of(2026, 11, 14))),
                List.of(monthly("du", 45_000, LocalDate.of(2026, 11, 1))), 1_230_000,
                List.of(new CardDue(CARD, "Visa", LocalDate.of(2026, 11, 13), 595_000)), List.of());
        LocalDate due = LocalDate.of(2026, 11, 13);
        // 12,300 now − du 450 − 19 days of AED 3,000 a month (a month counts as 30 days: 1,900)
        Projection without = e.freeOn(due, CARD);
        assertThat(without.free()).isEqualTo(Money.aed(1_230_000 - 45_000 - 190_000));
        // Counting the Visa bill too
        assertThat(e.freeOn(due, null).free()).isEqualTo(Money.aed(1_230_000 - 45_000 - 190_000 - 595_000));
    }

    @Test
    void an_earlier_bill_on_the_same_card_still_counts() {
        CashflowEngine e = engine(List.of(), List.of(), 1_230_000, List.of(
                new CardDue(CARD, "Visa", LocalDate.of(2026, 11, 13), 595_000),
                new CardDue(CARD, "Visa", LocalDate.of(2026, 12, 13), 30_000)), List.of());
        LocalDate due = LocalDate.of(2026, 12, 13);
        assertThat(e.freeOn(due, null).free()).isEqualTo(e.freeOn(due, CARD).free().minus(Money.aed(30_000)));
        assertThat(e.freeOn(due, CARD).why()).extracting(l -> l.label()).contains("Other card bills due by then");
    }

    @Test
    void goals_are_funded_in_priority_order_until_full() {
        GoalFact buffer = new GoalFact(UUID.randomUUID(), "Buffer", Tier.SURVIVAL, 2_500_000, 1_000_000, 500_000L, null, 10);
        GoalFact trip = new GoalFact(UUID.randomUUID(), "Trip", Tier.GOOD_LIFE, 1_200_000, 360_000, 150_000L, null, 50);
        CashflowEngine e = engine(List.of(salary(2_800_000, LocalDate.of(2026, 10, 28))), List.of(), 0, List.of(),
                List.of(buffer, trip));
        assertThat(e.savingFor(buffer.id())[0]).isEqualTo(Money.aed(500_000));
        assertThat(e.savingFor(buffer.id())[3]).isEqualTo(Money.aed(0));          // full after 3 months
        assertThat(e.saving(0)).isEqualTo(Money.aed(650_000));
    }

    // ---- pay day: the salary may not be in the typed balance yet (khaled, 26 Dec 2026)

    private static final LocalDate PAY_DAY = LocalDate.of(2026, 12, 26);

    private static CashflowEngine payDay(LocalDate today, LocalDate balancesAsOf, java.util.Set<CashflowEngine.Arrived> arrived,
                                         IncomeFact salary) {
        return new CashflowEngine(new Facts(today, "AED", List.of(salary),
                List.of(monthly("Rent", 1_500_000, LocalDate.of(2027, 1, 1))),
                List.of(new BudgetFact("Groceries", false, 300_000)), List.of(), 200_000, List.of(), balancesAsOf, arrived));
    }

    @Test
    void the_day_before_pay_day_counts_only_the_balance() {
        IncomeFact pay = salary(2_500_000, PAY_DAY);
        CashflowEngine e = payDay(PAY_DAY.minusDays(1), PAY_DAY.minusDays(1), java.util.Set.of(), pay);
        Cashflow.UntilNextIncome until = e.summary().untilNextIncome();
        assertThat(until.nextIncomeOn()).isEqualTo(PAY_DAY);
        assertThat(until.free().minor()).isEqualTo(200_000);
        assertThat(until.payPending()).isEmpty();
    }

    @Test
    void on_pay_day_a_salary_not_in_the_balance_yet_still_pays_the_bills_after_it() {
        IncomeFact pay = salary(2_500_000, PAY_DAY);
        // Balance typed yesterday, before the salary: the 1 Jan rent comes out of the salary, not the AED 2,000
        CashflowEngine e = payDay(PAY_DAY, PAY_DAY.minusDays(1), java.util.Set.of(), pay);
        Cashflow.UntilNextIncome until = e.summary().untilNextIncome();
        assertThat(until.nextIncomeOn()).isEqualTo(LocalDate.of(2027, 1, 26));
        assertThat(until.payPending()).singleElement().satisfies(p -> {
            assertThat(p.on()).isEqualTo(PAY_DAY);
            assertThat(p.amount().minor()).isEqualTo(2_500_000);
        });
        // Once it lands: AED 2,000 + 25,000 - 15,000 rent - 3,000 groceries
        assertThat(until.freeAfterPay().minor()).isEqualTo(200_000 + 2_500_000 - 1_500_000 - 300_000);
        assertThat(until.why()).anyMatch(l -> l.label().equals("Salary of 26 Dec, not in your balance yet"));
        // Until then, never more than the AED 2,000 really in the account (and never below zero just for the rent)
        assertThat(until.free().minor()).isEqualTo(200_000);
        // Same answer when the balance was typed early on pay day itself
        assertThat(payDay(PAY_DAY, PAY_DAY, java.util.Set.of(), pay).summary().untilNextIncome().freeAfterPay())
                .isEqualTo(until.freeAfterPay());
    }

    @Test
    void once_the_salary_is_in_it_is_not_counted_twice() {
        IncomeFact pay = salary(2_500_000, PAY_DAY);
        long pending = payDay(PAY_DAY, PAY_DAY.minusDays(1), java.util.Set.of(), pay).summary().untilNextIncome().freeAfterPay().minor();
        // A parent said "it's in"
        CashflowEngine said = payDay(PAY_DAY, PAY_DAY, java.util.Set.of(new CashflowEngine.Arrived(pay.id(), PAY_DAY)), pay);
        assertThat(said.payPending()).isEmpty();
        assertThat(said.summary().untilNextIncome().free().minor()).isEqualTo(pending - 2_500_000);
        assertThat(said.summary().untilNextIncome().freeAfterPay()).isNull();
        // The balance was typed again the day after pay day
        CashflowEngine later = payDay(PAY_DAY.plusDays(1), PAY_DAY.plusDays(1), java.util.Set.of(), pay);
        assertThat(later.payPending()).isEmpty();
    }

    @Test
    void the_day_after_pay_day_a_balance_from_before_it_still_adds_the_salary_once() {
        IncomeFact pay = salary(2_500_000, LocalDate.of(2026, 10, 26));
        CashflowEngine e = payDay(PAY_DAY.plusDays(1), LocalDate.of(2026, 10, 20), java.util.Set.of(), pay);
        // Only the latest pay day, not October's and November's too
        assertThat(e.payPending()).singleElement().satisfies(p -> assertThat(p.on()).isEqualTo(PAY_DAY));
    }

    @Test
    void december_bills_already_paid_are_not_counted_again() {
        IncomeFact pay = salary(2_500_000, PAY_DAY);
        CashflowEngine e = new CashflowEngine(new Facts(PAY_DAY, "AED", List.of(pay),
                List.of(monthly("Rent", 1_500_000, LocalDate.of(2026, 12, 1))),
                List.of(), List.of(), 200_000, List.of(), PAY_DAY.minusDays(1), java.util.Set.of()));
        // Only the 1 Jan rent counts before the next pay on 26 Jan
        assertThat(e.duesUntil(LocalDate.of(2027, 1, 25))).singleElement()
                .satisfies(d -> assertThat(d.on()).isEqualTo(LocalDate.of(2027, 1, 1)));
        assertThat(e.summary().untilNextIncome().freeAfterPay().minor()).isEqualTo(200_000 + 2_500_000 - 1_500_000);
    }

    @Test
    void with_little_left_after_the_salary_free_now_is_the_smaller_number() {
        IncomeFact pay = salary(1_600_000, PAY_DAY);
        // AED 2,000 + 16,000 - 15,000 rent - 3,000 groceries = 0 once it lands: nothing free now either
        Cashflow.UntilNextIncome u = payDay(PAY_DAY, PAY_DAY.minusDays(1), java.util.Set.of(), pay).summary().untilNextIncome();
        assertThat(u.freeAfterPay().minor()).isZero();
        assertThat(u.free().minor()).isZero();
    }

    // ---- the pay cycle: bills a parent marked as paid are not taken off again (khaled, 26 Dec 2026)

    private static CashflowEngine cycle(java.util.Set<CashflowEngine.Paid> paid, CommitmentFact... bills) {
        return new CashflowEngine(new Facts(PAY_DAY, "AED", List.of(salary(2_500_000, PAY_DAY)), List.of(bills),
                List.of(), List.of(), 2_600_000, List.of(), null, java.util.Set.of(), 0, paid, null));
    }

    @Test
    void a_bill_due_today_counts_until_it_is_marked_paid() {
        CommitmentFact du = monthly("du", 40_000, PAY_DAY);
        assertThat(cycle(java.util.Set.of(), du).summary().untilNextIncome().dues())
                .anySatisfy(d -> {
                    assertThat(d.on()).isEqualTo(PAY_DAY);
                    assertThat(d.commitmentId()).isEqualTo(du.id());
                    assertThat(d.note()).isEqualTo("Due today");
                });
        assertThat(cycle(java.util.Set.of(new CashflowEngine.Paid(du.id(), PAY_DAY)), du).summary().untilNextIncome().dues())
                .noneMatch(d -> d.on().equals(PAY_DAY));
    }

    @Test
    void rent_paid_early_from_last_months_pay_is_not_taken_off_again() {
        CommitmentFact rent = monthly("Rent", 1_500_000, LocalDate.of(2027, 1, 1));
        long before = cycle(java.util.Set.of(), rent).summary().untilNextIncome().free().minor();
        long after = cycle(java.util.Set.of(new CashflowEngine.Paid(rent.id(), LocalDate.of(2027, 1, 1))), rent)
                .summary().untilNextIncome().free().minor();
        assertThat(after - before).isEqualTo(1_500_000);
    }

    @Test
    void a_short_cycle_lists_the_bills_that_make_it_short() {
        CommitmentFact rent = monthly("Rent", 2_000_000, LocalDate.of(2027, 1, 1));
        CommitmentFact school = monthly("School bus", 900_000, LocalDate.of(2027, 1, 5));
        Cashflow.UntilNextIncome u = cycle(java.util.Set.of(), rent, school).summary().untilNextIncome();
        assertThat(u.free().minor()).isNegative();
        assertThat(u.dues()).extracting(Cashflow.DueView::name).containsExactly("Rent", "School bus");
    }
}
