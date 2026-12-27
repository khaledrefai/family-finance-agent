package ae.familyfinance.core.overview;

import ae.familyfinance.core.overview.OverviewEngine.AccountIn;
import ae.familyfinance.core.overview.OverviewEngine.BudgetIn;
import ae.familyfinance.core.overview.OverviewEngine.DueIn;
import ae.familyfinance.core.overview.OverviewEngine.Facts;
import ae.familyfinance.core.overview.OverviewEngine.GoalIn;
import ae.familyfinance.core.overview.OverviewEngine.Overview;
import ae.familyfinance.core.overview.OverviewEngine.RequestIn;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OverviewEngineTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 27);

    static long aed(long major) {
        return major * 100;
    }

    static final List<AccountIn> ACCOUNTS = List.of(
            new AccountIn("BANK", "ENBD", aed(9000), false, null, 0),
            new AccountIn("BANK", "Savings", aed(5000), false, null, 0),
            new AccountIn("CASH", "Cash", aed(650), false, null, 0),
            new AccountIn("CREDIT_CARD", "Visa", aed(2400), false, null, 0));

    static Facts facts(List<AccountIn> accounts, List<BudgetIn> budgets, Long free, String pay, List<DueIn> dues,
                       List<RequestIn> waiting) {
        return new Facts(TODAY, "AED", accounts, aed(4100), aed(3200), aed(5000), budgets,
                List.of(new GoalIn("Summer trip", aed(3600), aed(12000)), new GoalIn("Emergency buffer", aed(5000), aed(5000))),
                free, pay, dues, waiting);
    }

    static Facts calm() {
        return facts(ACCOUNTS, List.of(), aed(4000), null, List.of(), List.of());
    }

    @Test
    void addsBanksAndCashButKeepsCardsAndSavingsApart() {
        Overview o = OverviewEngine.overview(calm());
        assertThat(o.have().minor()).isEqualTo(aed(14650));
        assertThat(o.owedOnCards().minor()).isEqualTo(aed(2400));
        assertThat(o.cards()).isEqualTo(1);
        assertThat(o.paidOut().text()).isEqualTo("AED 4,100");
        assertThat(o.outsideBudgets().text()).isEqualTo("AED 900");
        assertThat(o.spent().text()).isEqualTo("AED 3,200");
        assertThat(o.budgeted().text()).isEqualTo("AED 5,000");
        assertThat(o.spentPercent()).isEqualTo(64);
        assertThat(o.overBudget()).isFalse();
        // Saved is in the goals and never added to the money you have
        assertThat(o.saved().minor()).isEqualTo(aed(8600));
        assertThat(o.savedTarget().minor()).isEqualTo(aed(17000));
        assertThat(o.goals()).isEqualTo(2);
    }

    @Test
    void aWaitingChildComesFirst() {
        Overview o = OverviewEngine.overview(facts(ACCOUNTS, List.of(), aed(-100), "Salary", List.of(),
                List.of(new RequestIn("Layla", "Headphones", aed(300)), new RequestIn("Adam", "PS5 game", aed(40)))));
        assertThat(o.next().kind()).isEqualTo("REQUEST");
        assertThat(o.next().title()).isEqualTo("Layla asks for headphones");
        assertThat(o.next().text()).isEqualTo("AED 300. Approve or decline it below. 1 more waiting.");
        assertThat(o.next().href()).isEqualTo("#needs-you");
    }

    @Test
    void noBankBalanceAsksForOne() {
        Overview o = OverviewEngine.overview(facts(List.of(), List.of(), null, null, List.of(), List.of()));
        assertThat(o.hasBalance()).isFalse();
        assertThat(o.next().kind()).isEqualTo("BALANCE");
    }

    @Test
    void payToConfirmThenShortThenABillThisWeek() {
        List<DueIn> dues = List.of(new DueIn("du", TODAY.plusDays(10), aed(450)), new DueIn("Rent", TODAY.plusDays(3), aed(10000)));
        assertThat(OverviewEngine.overview(facts(ACCOUNTS, List.of(), aed(-500), "Salary", dues, List.of())).next().kind())
                .isEqualTo("PAY");
        Overview shortMonth = OverviewEngine.overview(facts(ACCOUNTS, List.of(), aed(-500), null, dues, List.of()));
        assertThat(shortMonth.next().title()).isEqualTo("You are AED 500 short until pay day");
        assertThat(shortMonth.next().tone()).isEqualTo("bad");
        Overview bill = OverviewEngine.overview(facts(ACCOUNTS, List.of(), aed(4000), null, dues, List.of()));
        assertThat(bill.next().title()).isEqualTo("Pay Rent, due in 3 days");
        assertThat(bill.next().text()).isEqualTo("AED 10,000. Mark it paid once it is done.");
    }

    @Test
    void aBillMoreThanAWeekAwayLetsABudgetLead() {
        List<DueIn> dues = List.of(new DueIn("du", TODAY.plusDays(10), aed(450)));
        List<BudgetIn> budgets = List.of(new BudgetIn("Eating out", "HEADING_OVER", 0, null),
                new BudgetIn("Groceries", "OVER", aed(120), "Groceries is AED 120 over"));
        Overview o = OverviewEngine.overview(facts(ACCOUNTS, budgets, aed(4000), null, dues, List.of()));
        assertThat(o.next().title()).isEqualTo("Groceries is over by AED 120");
        assertThat(o.next().href()).isEqualTo("/parent/money/budgets");
    }

    @Test
    void aShortCardBillComesBeforeBudgets() {
        List<AccountIn> acc = List.of(new AccountIn("BANK", "ENBD", aed(900), false, null, 0),
                new AccountIn("CREDIT_CARD", "Visa", aed(5900), true, LocalDate.of(2027, 1, 5), aed(1100)));
        Overview o = OverviewEngine.overview(facts(acc, List.of(new BudgetIn("Groceries", "OVER", aed(1), null)),
                aed(10), null, List.of(), List.of()));
        assertThat(o.next().title()).isEqualTo("Visa bill due 5 Jan is not covered");
    }

    @Test
    void allCalmPointsAtTheGoal() {
        Overview o = OverviewEngine.overview(calm());
        assertThat(o.next().kind()).isEqualTo("GOAL");
        assertThat(o.next().title()).isEqualTo("All good. Keep saving for Summer trip");
        assertThat(o.next().text()).isEqualTo("AED 8,400 still to go.");
    }
}
