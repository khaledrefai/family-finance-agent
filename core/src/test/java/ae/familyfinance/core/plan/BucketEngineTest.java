package ae.familyfinance.core.plan;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.plan.BucketEngine.Needs;
import ae.familyfinance.core.plan.BucketEngine.Share;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BucketEngineTest {

    private static final Money INCOME = Money.aed(3_450_000);

    private static Needs needs(long commitments, long everyday, long goals) {
        return new Needs(INCOME, Money.aed(commitments), List.of(), Money.aed(everyday), List.of(), Money.aed(goals),
                List.of(), new Money[0]);
    }

    private static int bp(List<Share> shares, BucketKind kind) {
        return shares.stream().filter(x -> x.kind() == kind).findFirst().orElseThrow().shareBp();
    }

    @Test
    void refit_takes_a_new_bill_from_fun_then_invest_and_keeps_the_rest() {
        // Income AED 34,500, a confirmed split: bills 10%, everyday 20%, goals 55%, invest 5%, fun 8%, giving 2%
        List<Share> old = List.of(new Share(BucketKind.COMMITMENTS, 1000, "x"), new Share(BucketKind.EVERYDAY, 2000, "x"),
                new Share(BucketKind.GOALS, 5500, "Mine"), new Share(BucketKind.INVEST_ASIDE, 500, "x"),
                new Share(BucketKind.FUN, 800, "x"), new Share(BucketKind.GIVING, 200, "x"));
        // Bills go from AED 3,450 to AED 4,830 (14%): 4 points more, Fun has 8
        List<Share> fitted = BucketEngine.refit(old, needs(483_000, 690_000, 0), false);
        assertThat(bp(fitted, BucketKind.COMMITMENTS)).isEqualTo(1400);
        assertThat(bp(fitted, BucketKind.FUN)).isEqualTo(400);
        assertThat(bp(fitted, BucketKind.GOALS)).isEqualTo(5500);
        assertThat(fitted.stream().mapToInt(Share::shareBp).sum()).isEqualTo(BucketEngine.WHOLE);
        assertThat(BucketEngine.problems(fitted, needs(483_000, 690_000, 0))).isEmpty();
        // A big loan: 10 points more, so Fun (8) and then 2 from invest
        List<Share> big = BucketEngine.refit(old, needs(690_000, 690_000, 0), false);
        assertThat(bp(big, BucketKind.FUN)).isZero();
        assertThat(bp(big, BucketKind.INVEST_ASIDE)).isEqualTo(300);
        assertThat(bp(big, BucketKind.GOALS)).isEqualTo(5500);
        // The bill ended (5 points freed): Fun fills to 10% (2 points), the other 3 go to set aside (no goal here)
        List<Share> freed = BucketEngine.refit(old, needs(172_500, 690_000, 0), false);
        assertThat(bp(freed, BucketKind.COMMITMENTS)).isEqualTo(500);
        assertThat(bp(freed, BucketKind.FUN)).isEqualTo(1000);
        assertThat(bp(freed, BucketKind.INVEST_ASIDE)).isEqualTo(800);
        // On a split the parent typed, Fun gets all of it
        assertThat(bp(BucketEngine.refit(old, needs(172_500, 690_000, 0), true), BucketKind.FUN)).isEqualTo(1300);
        // Nothing changed: nothing to save
        assertThat(BucketEngine.refit(old, needs(345_000, 690_000, 0), false)).isNull();
    }

    @Test
    void amounts_add_up_to_the_income_to_the_fils() {
        List<Share> shares = List.of(new Share(BucketKind.COMMITMENTS, 3333, null), new Share(BucketKind.EVERYDAY, 3333, null),
                new Share(BucketKind.FUN, 3334, null));
        Map<BucketKind, Money> amounts = BucketEngine.amounts(Money.aed(100_001), shares);
        assertThat(amounts.values().stream().mapToLong(Money::minor).sum()).isEqualTo(100_001);
    }

    @Test
    void the_suggestion_covers_commitments_everyday_and_goals_first() {
        Needs n = needs(1_470_900, 739_333, 650_000);
        List<Share> s = BucketEngine.suggestion(n);
        assertThat(s.stream().mapToInt(Share::shareBp).sum()).isEqualTo(BucketEngine.WHOLE);
        assertThat(BucketEngine.problems(s, n)).isEmpty();
        Map<BucketKind, Money> amounts = BucketEngine.amounts(INCOME, s);
        assertThat(amounts.get(BucketKind.COMMITMENTS)).isGreaterThanOrEqualTo(Money.aed(1_470_900));
        assertThat(amounts.get(BucketKind.EVERYDAY)).isGreaterThanOrEqualTo(Money.aed(739_333));
        assertThat(amounts.get(BucketKind.GOALS)).isGreaterThanOrEqualTo(Money.aed(650_000));
    }

    @Test
    void a_split_that_starves_commitments_is_refused() {
        Needs n = needs(1_470_900, 739_333, 650_000);
        List<Share> s = List.of(new Share(BucketKind.COMMITMENTS, 2000, null), new Share(BucketKind.FUN, 8000, null));
        assertThat(BucketEngine.problems(s, n)).anyMatch(p -> p.startsWith("Commitments needs at least"));
    }

    @Test
    void shares_must_add_up_to_100_percent() {
        List<Share> s = List.of(new Share(BucketKind.COMMITMENTS, 5000, null), new Share(BucketKind.FUN, 4000, null));
        assertThat(BucketEngine.problems(s, needs(0, 0, 0))).contains("The shares add up to 90%, not 100%");
    }

    @Test
    void a_split_typed_in_aed_holds_each_amount_and_fun_gets_the_rest() {
        Map<BucketKind, Money> typed = Map.of(BucketKind.COMMITMENTS, Money.aed(1_470_900), BucketKind.EVERYDAY, Money.aed(800_000),
                BucketKind.GOALS, Money.aed(650_000), BucketKind.INVEST_ASIDE, Money.aed(100_000), BucketKind.GIVING, Money.aed(0));
        List<Share> s = BucketEngine.fromAmounts(INCOME, typed);
        assertThat(s.stream().mapToInt(Share::shareBp).sum()).isEqualTo(BucketEngine.WHOLE);
        assertThat(BucketEngine.problems(s, needs(1_470_900, 739_333, 650_000))).isEmpty();
        Map<BucketKind, Money> amounts = BucketEngine.amounts(INCOME, s);
        typed.forEach((kind, m) -> assertThat(amounts.get(kind)).isGreaterThanOrEqualTo(m));
        // 34,500 less 30,209 typed: about AED 4,291 of fun, give or take a dirham of rounding
        assertThat(amounts.get(BucketKind.FUN).minor()).isBetween(428_000L, 429_200L);
        assertThat(s).filteredOn(x -> x.kind() == BucketKind.GIVING).first().extracting(Share::shareBp).isEqualTo(0);
    }

    @Test
    void a_split_typed_to_the_last_dirham_still_adds_up_to_100_percent() {
        // Every share rounded up would come to more than 100%: the overflow comes off the biggest bucket after commitments
        Map<BucketKind, Money> typed = Map.of(BucketKind.COMMITMENTS, Money.aed(1_000_100), BucketKind.EVERYDAY, Money.aed(1_000_100),
                BucketKind.GOALS, Money.aed(1_449_800));
        List<Share> s = BucketEngine.fromAmounts(INCOME, typed);
        assertThat(s.stream().mapToInt(Share::shareBp).sum()).isEqualTo(BucketEngine.WHOLE);
        assertThat(BucketEngine.amounts(INCOME, s).get(BucketKind.COMMITMENTS)).isGreaterThanOrEqualTo(Money.aed(1_000_100));
    }

    private static Needs withGoal(long commitments, long everyday, long goals) {
        var g = new ae.familyfinance.core.plan.CashflowEngine.GoalFact(java.util.UUID.randomUUID(), "Emergency buffer",
                Tier.SURVIVAL, 4_100_000, 0, goals, null, 10);
        return new Needs(INCOME, Money.aed(commitments), List.of(), Money.aed(everyday), List.of(), Money.aed(goals),
                List.of(g), new Money[]{Money.aed(goals)});
    }

    @Test
    void fun_keeps_a_tenth_and_the_rest_goes_to_the_goals() {
        Needs n = withGoal(46_700, 450_667, 130_000); // a family on 34,500 with few bills due this month
        List<Share> s = BucketEngine.suggestion(n);
        assertThat(s.stream().mapToInt(Share::shareBp).sum()).isEqualTo(BucketEngine.WHOLE);
        Map<BucketKind, Money> a = BucketEngine.amounts(INCOME, s);
        assertThat(a.get(BucketKind.FUN)).isEqualTo(Money.aed(345_000));
        assertThat(a.get(BucketKind.EVERYDAY)).isGreaterThanOrEqualTo(Money.aed(450_667));
        assertThat(a.get(BucketKind.GOALS)).isGreaterThan(Money.aed(2_000_000));
        assertThat(s).filteredOn(x -> x.kind() == BucketKind.GOALS).first().extracting(Share::reason).asString()
                .contains("so the goals fill sooner");
        assertThat(BucketEngine.view(null, null, "ENGINE", "December", s, n).warnings()).isEmpty();
    }

    @Test
    void with_no_goal_yet_the_rest_is_set_aside() {
        List<Share> s = BucketEngine.suggestion(needs(46_700, 450_667, 0));
        Map<BucketKind, Money> a = BucketEngine.amounts(INCOME, s);
        assertThat(a.get(BucketKind.FUN)).isEqualTo(Money.aed(345_000));
        assertThat(a.get(BucketKind.GOALS)).isEqualTo(Money.aed(0));
        assertThat(a.get(BucketKind.INVEST_ASIDE)).isGreaterThan(Money.aed(2_000_000));
    }

    @Test
    void a_short_bucket_is_explained_in_plain_words() {
        Needs n = needs(46_700, 450_667, 0);
        List<Share> s = List.of(new Share(BucketKind.COMMITMENTS, 200, null), new Share(BucketKind.EVERYDAY, 1000, null),
                new Share(BucketKind.FUN, 8800, null));
        List<String> w = BucketEngine.view(null, null, "PARENT", "December", s, n).warnings();
        assertThat(w.get(0)).isEqualTo("This split doesn't cover the basics. This month's bills and the budgets need "
                + "AED 4,973.67, and it gives them AED 4,140.");
        assertThat(w).contains("Your budgets and pocket money come to AED 4,506.67 a month, but this split gives everyday "
                + "spending AED 3,450, AED 1,056.67 too little.");
        assertThat(String.join(" ", w)).doesNotContain("Survival").doesNotContain("ommitments");
    }
}
