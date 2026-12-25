package ae.familyfinance.core.freshstart;

import ae.familyfinance.core.freshstart.FreshStartEngine.AccountIn;
import ae.familyfinance.core.freshstart.FreshStartEngine.BudgetIn;
import ae.familyfinance.core.freshstart.FreshStartEngine.BudgetLine;
import ae.familyfinance.core.freshstart.FreshStartEngine.Facts;
import ae.familyfinance.core.freshstart.FreshStartEngine.Plan;
import ae.familyfinance.core.freshstart.FreshStartEngine.Progress;
import ae.familyfinance.core.freshstart.FreshStartEngine.Spent;
import ae.familyfinance.core.freshstart.FreshStartEngine.State;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.plan.CashflowEngine.Due;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class FreshStartEngineTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 25);
    static final LocalDate PAY = LocalDate.of(2027, 1, 1);
    static final UUID BANK = UUID.randomUUID();

    static long aed(long major) {
        return major * 100;
    }

    static List<BudgetIn> budgets() {
        return List.of(new BudgetIn("GROCERIES", "Groceries", aed(3000)), new BudgetIn("TRANSPORT", "Transport", aed(900)),
                new BudgetIn("EATING_OUT", "Eating out", aed(1200)), new BudgetIn("ENTERTAINMENT", "Entertainment", aed(600)));
    }

    static Facts facts(long nowMajor, List<Due> dues) {
        return new Facts(TODAY, "AED", PAY, "Salary",
                List.of(new AccountIn(BANK, "ENBD current", "1234", aed(8000), TODAY.minusDays(10), aed(1200), aed(nowMajor))),
                dues, budgets(), aed(5000));
    }

    static Due due(String name, LocalDate on, long major) {
        return new Due(name, on, Money.aed(aed(major)), null);
    }

    @Test
    void theGapIsWhatLeftTheAccountThatNobodyRecorded() {
        Plan p = FreshStartEngine.plan(facts(5000, List.of()));
        // 8,000 typed 10 days ago, 1,200 recorded since: we expected 6,800 and there is 5,000
        assertThat(p.accounts().get(0).expected().minor()).isEqualTo(aed(6800));
        assertThat(p.unplaced().minor()).isEqualTo(aed(1800));
        assertThat(p.extra().minor()).isZero();
        assertThat(p.notes().get(0)).startsWith("AED 1,800 left your accounts that the app can't place");
    }

    @Test
    void moreThanExpectedIsNotAGap() {
        Plan p = FreshStartEngine.plan(facts(7000, List.of()));
        assertThat(p.unplaced().minor()).isZero();
        assertThat(p.extra().minor()).isEqualTo(aed(200));
    }

    @Test
    void enoughMoneyKeepsTheUsualBudgetsForTheDaysLeft() {
        Plan p = FreshStartEngine.plan(facts(5000, List.of(due("du", LocalDate.of(2026, 12, 28), 400))));
        // 25 Dec up to 31 Dec: 7 days
        assertThat(p.days()).isEqualTo(7);
        assertThat(p.until()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(p.mustPay().minor()).isEqualTo(aed(400));
        assertThat(p.left().minor()).isEqualTo(aed(4600));
        assertThat(p.state()).isEqualTo(State.OK);
        // Groceries 3,000 a month × 7 ÷ 30 = 700
        assertThat(line(p, "GROCERIES").amount().minor()).isEqualTo(aed(700));
        assertThat(p.usualTotal().minor()).isEqualTo(aed(700 + 210 + 280 + 140));
        assertThat(p.spare().minor()).isEqualTo(aed(4600 - 1330));
        assertThat(p.perDay().minor()).isEqualTo(aed(657)); // 4,600 ÷ 7, rounded down
        assertThat(p.headline()).isEqualTo("You have AED 5,000. After AED 400 of bills before Salary on Fri 1 Jan,"
                + " AED 4,600 is left for 7 days: about AED 657 a day.");
    }

    @Test
    void tightMoneyFeedsTheEssentialsFirst() {
        Plan p = FreshStartEngine.plan(facts(1500, List.of(due("Rent", LocalDate.of(2026, 12, 30), 500))));
        assertThat(p.state()).isEqualTo(State.TIGHT);
        // 1,000 left: groceries 700 + transport 210 first, then 90 shared by eating out (280) and fun (140)
        assertThat(line(p, "GROCERIES").amount().minor()).isEqualTo(aed(700));
        assertThat(line(p, "TRANSPORT").amount().minor()).isEqualTo(aed(210));
        assertThat(line(p, "EATING_OUT").amount().minor()).isEqualTo(aed(60));
        assertThat(line(p, "ENTERTAINMENT").amount().minor()).isEqualTo(aed(30));
        assertThat(p.lines().stream().mapToLong(l -> l.amount().minor()).sum()).isEqualTo(aed(1000));
        assertThat(p.lines().get(0).category()).isEqualTo("GROCERIES"); // essentials listed first
    }

    @Test
    void veryTightMoneyGoesOnlyToTheEssentials() {
        Plan p = FreshStartEngine.plan(facts(455, List.of()));
        assertThat(line(p, "EATING_OUT").amount().minor()).isZero();
        assertThat(line(p, "ENTERTAINMENT").amount().minor()).isZero();
        assertThat(line(p, "GROCERIES").amount().minor() + line(p, "TRANSPORT").amount().minor()).isEqualTo(aed(455));
        assertThat(p.notes()).anyMatch(n -> n.endsWith("the rest wait until pay day."));
    }

    @Test
    void shortWhenTheBillsAreMoreThanTheMoney() {
        Plan p = FreshStartEngine.plan(facts(300, List.of(due("School bus", LocalDate.of(2026, 12, 29), 800))));
        assertThat(p.state()).isEqualTo(State.SHORT);
        assertThat(p.shortBy().minor()).isEqualTo(aed(500));
        assertThat(p.perDay().minor()).isZero();
        assertThat(p.lines()).allMatch(l -> l.amount().minor() == 0);
        assertThat(p.headline()).endsWith("You are AED 500 short.");
        assertThat(p.tips().get(0)).isEqualTo("Moving AED 500 from savings would cover the gap.");
    }

    @Test
    void billsAfterPayDayDoNotCount() {
        Plan p = FreshStartEngine.plan(facts(5000, List.of(due("Rent", PAY, 6000), due("du", TODAY, 400))));
        assertThat(p.mustPay().minor()).isZero();
    }

    @Test
    void noBudgetsMeansOneEverydayLine() {
        Facts f = new Facts(TODAY, "AED", null, null,
                List.of(new AccountIn(BANK, "Cash", null, aed(700), TODAY, 0, aed(700))), List.of(), List.of(), 0);
        Plan p = FreshStartEngine.plan(f);
        assertThat(p.until()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(p.lines()).singleElement().satisfies(l -> {
            assertThat(l.category()).isEqualTo("EVERYDAY");
            assertThat(l.amount().minor()).isEqualTo(aed(700));
        });
        assertThat(p.headline()).contains("before the month ends");
    }

    @Test
    void progressCountsWhatWasSpentSinceTheStart() {
        Progress p = FreshStartEngine.progress(UUID.randomUUID(), TODAY, LocalDate.of(2026, 12, 31),
                LocalDate.of(2026, 12, 28), "AED", aed(1000), aed(1800),
                List.of(new Spent("GROCERIES", "Groceries", aed(700), aed(350)), new Spent("TRANSPORT", "Transport", aed(210), aed(250))));
        assertThat(p.daysLeft()).isEqualTo(4);
        assertThat(p.spent().minor()).isEqualTo(aed(600));
        assertThat(p.leftNow().minor()).isEqualTo(aed(400));
        assertThat(p.perDayNow().minor()).isEqualTo(aed(100));
        assertThat(p.lines().get(1).over().minor()).isEqualTo(aed(40));
        assertThat(p.headline()).isEqualTo("AED 400 left for the next 4 days: about AED 100 a day.");
    }

    static BudgetLine line(Plan p, String category) {
        return p.lines().stream().filter(l -> l.category().equals(category)).findFirst().orElseThrow();
    }
}
