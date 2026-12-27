package ae.familyfinance.core.budgets;

import ae.familyfinance.core.budgets.BudgetEngine.AllOut;
import ae.familyfinance.core.budgets.BudgetEngine.Out;
import org.junit.jupiter.api.Test;

import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AllOutTest {

    @Test
    void everythingPaidOutCountsBudgetsOrNot() {
        AllOut a = BudgetEngine.allOut(List.of(
                new Out("GROCERIES", "Groceries", 240000, 9, 300000L),
                new Out("ENTERTAINMENT", "Entertainment", 0, 0, 60000L),
                new Out("CHARITY", "Charity", 50000, 1, null),
                new Out("POCKET_MONEY", "Pocket money", 64000, 4, null),
                new Out("BILLS", "Bills paid", 90000, 1, null)), YearMonth.of(2026, 12), true, "AED");
        assertThat(a.total().text()).isEqualTo("AED 4,440");
        assertThat(a.inBudgets().text()).isEqualTo("AED 2,400");
        assertThat(a.budgeted().text()).isEqualTo("AED 3,600");
        assertThat(a.outsideBudgets().text()).isEqualTo("AED 1,140");
        assertThat(a.bills().text()).isEqualTo("AED 900");
        // Biggest first; a budget with nothing spent still shows, at the end
        assertThat(a.groups()).extracting(BudgetEngine.OutGroup::category)
                .containsExactly("GROCERIES", "BILLS", "POCKET_MONEY", "CHARITY", "ENTERTAINMENT");
        assertThat(a.groups().get(0).budget()).isTrue();
        assertThat(a.groups().get(0).sharePercent()).isEqualTo(54);
        assertThat(a.groups().get(3).limit()).isNull();
        assertThat(a.monthLabel()).isEqualTo("December");
    }
}
