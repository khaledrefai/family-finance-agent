package ae.familyfinance.core.budgets;

import ae.familyfinance.core.budgets.BucketSpendEngine.BucketLine;
import ae.familyfinance.core.budgets.BucketSpendEngine.Cat;
import ae.familyfinance.core.budgets.BucketSpendEngine.Table;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.plan.BucketKind;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BucketSpendEngineTest {

    private static Table table(List<Cat> cats, long pocket, long billsPaid, int bills) {
        Map<BucketKind, Money> planned = new EnumMap<>(BucketKind.class);
        planned.put(BucketKind.COMMITMENTS, Money.aed(800_000));
        planned.put(BucketKind.EVERYDAY, Money.aed(500_000));
        planned.put(BucketKind.GOALS, Money.aed(200_000));
        planned.put(BucketKind.INVEST_ASIDE, Money.aed(50_000));
        planned.put(BucketKind.FUN, Money.aed(100_000));
        planned.put(BucketKind.GIVING, Money.aed(20_000));
        return BucketSpendEngine.table(new BucketSpendEngine.In("December", true, "AED", planned, cats, pocket,
                billsPaid, bills, 300_000, 1_000_000));
    }

    private static BucketLine bucket(Table t, BucketKind kind) {
        return t.buckets().stream().filter(b -> b.kind() == kind).findFirst().orElseThrow();
    }

    @Test
    void each_payment_lands_in_one_bucket() {
        Table t = table(List.of(
                new Cat("GROCERIES", "Groceries", 300_000L, 61_300),
                new Cat("TRANSPORT", "Transport", 50_000L, 70_000),
                new Cat("POCKET_MONEY", "Pocket money", null, 20_000),
                new Cat("CHARITY", "Charity", null, 5_000),
                new Cat("SHOPPING", "Shopping", null, 12_000),
                new Cat("DEBT", "Paying off a debt", null, 40_000)), 69_333, 450_000, 3);

        BucketLine bills = bucket(t, BucketKind.COMMITMENTS);
        assertThat(bills.spent().text()).isEqualTo("AED 4,900");
        assertThat(bills.left().text()).isEqualTo("AED 3,100");
        assertThat(bills.rows()).extracting(BucketSpendEngine.Row::label).containsExactly("3 bills marked paid", "Paying off a debt");

        BucketLine everyday = bucket(t, BucketKind.EVERYDAY);
        assertThat(everyday.rows()).extracting(BucketSpendEngine.Row::label)
                .containsExactly("Transport", "Groceries", "Kids' pocket money");
        assertThat(everyday.spent().minor()).isEqualTo(61_300 + 70_000 + 20_000);
        var transport = everyday.rows().get(0);
        assertThat(transport.over().text()).isEqualTo("AED 200");
        assertThat(transport.left().minor()).isZero();
        assertThat(transport.percent()).isEqualTo(140);
        assertThat(everyday.rows().get(2).planned().minor()).isEqualTo(69_333);

        assertThat(bucket(t, BucketKind.FUN).spent().text()).isEqualTo("AED 120");
        assertThat(bucket(t, BucketKind.FUN).rows().get(0).planned()).isNull();
        assertThat(bucket(t, BucketKind.GIVING).spent().text()).isEqualTo("AED 50");

        BucketLine goals = bucket(t, BucketKind.GOALS);
        assertThat(goals.spent()).isNull();
        assertThat(goals.note()).contains("AED 3,000 of AED 10,000");

        assertThat(t.planned().text()).isEqualTo("AED 16,700");
        assertThat(t.spent().minor()).isEqualTo(450_000 + 40_000 + 151_300 + 12_000 + 5_000);
    }

    @Test
    void pocket_money_budget_shows_before_any_is_given() {
        Table t = table(List.of(new Cat("GROCERIES", "Groceries", 300_000L, 0)), 69_333, 0, 0);
        BucketLine everyday = bucket(t, BucketKind.EVERYDAY);
        assertThat(everyday.rows()).extracting(BucketSpendEngine.Row::label).containsExactly("Groceries", "Kids' pocket money");
        assertThat(everyday.spent().minor()).isZero();
        assertThat(bucket(t, BucketKind.COMMITMENTS).rows()).isEmpty();
        assertThat(bucket(t, BucketKind.COMMITMENTS).note()).contains("None yet");
        assertThat(bucket(t, BucketKind.FUN).note()).contains("None yet");
    }
}
