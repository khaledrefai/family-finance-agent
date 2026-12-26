package ae.familyfinance.core.setup;

import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.plan.CommitmentKind;
import ae.familyfinance.core.plan.Frequency;
import ae.familyfinance.core.setup.InterviewEngine.Answers;
import ae.familyfinance.core.setup.InterviewEngine.BillDraft;
import ae.familyfinance.core.setup.InterviewEngine.Child;
import ae.familyfinance.core.setup.InterviewEngine.Draft;
import ae.familyfinance.core.setup.InterviewEngine.Extra;
import ae.familyfinance.core.setup.InterviewEngine.Home;
import ae.familyfinance.core.setup.InterviewEngine.Parent;
import ae.familyfinance.core.setup.InterviewEngine.Pay;
import ae.familyfinance.core.setup.StarterBudgetEngine.Level;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InterviewEngineTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 25);

    static Answers haddads(boolean car, String helper) {
        return new Answers(
                List.of(new Parent("Omar", null), new Parent("Sara", null)),
                List.of(new Child("Layla", 13, true, "45,000", 3), new Child("Adam", 9, true, "36000", 3),
                        new Child("Noor", 3, false, null, null)),
                new Home("RENT", "120000", 4, LocalDate.of(2027, 1, 15), null),
                List.of(new Pay(0, "28000", false, null, 25), new Pay(1, "8000", true, "6500", 28)),
                car, car ? "2100" : null, helper, "900", "450", List.of(), null);
    }

    @Test
    void a_family_with_school_kids_rent_in_cheques_and_two_pays_is_drafted() {
        Draft d = InterviewEngine.draft(haddads(true, null), "AED", TODAY, null, null, false);

        assertThat(d.people()).extracting(InterviewEngine.Person::key)
                .containsExactly("parent-0", "parent-1", "child-0", "child-1", "child-2");
        assertThat(d.people().get(0).login()).isFalse(); // already has one
        assertThat(d.people().get(4).login()).isFalse(); // Noor is 3
        assertThat(d.people().get(2).ageBand()).isNotNull();

        // Sara's commission is planned on her careful month
        assertThat(d.incomes()).hasSize(2);
        assertThat(d.incomes().get(1).planned().minor()).isEqualTo(650_000);
        assertThat(d.income().minor()).isEqualTo(3_450_000);
        assertThat(d.incomes().get(0).nextOn()).isEqualTo(LocalDate.of(2027, 1, 25));
        assertThat(d.incomes().get(1).nextOn()).isEqualTo(LocalDate.of(2026, 12, 28));

        BillDraft rent = d.bills().get(0);
        assertThat(rent.kind()).isEqualTo(CommitmentKind.RENT);
        assertThat(rent.frequency()).isEqualTo(Frequency.QUARTERLY);
        assertThat(rent.amount().minor()).isEqualTo(3_000_000);
        assertThat(rent.monthly().minor()).isEqualTo(1_000_000);

        BillDraft layla = d.bills().get(1);
        assertThat(layla.name()).isEqualTo("School fees, Layla");
        assertThat(layla.frequency()).isEqualTo(Frequency.TERMLY);
        assertThat(layla.amount().minor()).isEqualTo(1_500_000);
        assertThat(layla.nextDueOn()).isEqualTo(LocalDate.of(2027, 1, 4));
        assertThat(layla.estimate()).isTrue();
        assertThat(d.bills()).extracting(BillDraft::name)
                .containsExactly("Rent", "School fees, Layla", "School fees, Adam", "Car loan", "DEWA", "Phone and internet");

        // Pocket money only for the kids with a login; Noor still counts in groceries
        assertThat(d.pocket()).extracting(InterviewEngine.PocketDraft::key).containsExactly("child-0", "child-1");
        assertThat(d.budgets().pocket()).isEmpty();
        long groceries = d.budgets().lines().get(0).amount().minor();
        assertThat(groceries).isLessThanOrEqualTo(2 * 90_000 + 3 * 50_000);
        assertThat(d.levels()).containsEntry("TRANSPORT", Level.USUAL);
    }

    @Test
    void the_rules_pick_lower_transport_without_a_car_and_more_groceries_with_a_helper() {
        Draft d = InterviewEngine.draft(haddads(false, "3500"), "AED", TODAY, null, null, false);
        assertThat(d.levels()).containsEntry("TRANSPORT", Level.LOW).containsEntry("GROCERIES", Level.HIGH);
        assertThat(d.reasons().get("TRANSPORT")).contains("No car");
        assertThat(d.bills()).extracting(BillDraft::name).contains("Helper's salary");
    }

    @Test
    void the_planners_levels_and_reasons_replace_the_rules_but_only_for_known_budgets() {
        Draft d = InterviewEngine.draft(haddads(true, null), "AED", TODAY,
                Map.of("EATING_OUT", Level.LOW, "CASINO", Level.HIGH), Map.of("EATING_OUT", "Mostly home cooking"), true);
        assertThat(d.levels()).containsEntry("EATING_OUT", Level.LOW).doesNotContainKey("CASINO");
        assertThat(d.budgets().lines().get(2).reason()).startsWith("Mostly home cooking");
    }

    @Test
    void rent_in_two_cheques_gets_its_own_dates() {
        Answers a = new Answers(List.of(new Parent("Huda", null)), List.of(),
                new Home("RENT", "80000", 2, LocalDate.of(2027, 2, 1), null),
                List.of(new Pay(0, "20000", false, null, 1)), false, null, null, null, null,
                List.of(new Extra("Gym", CommitmentKind.SUBSCRIPTION, "300", Frequency.MONTHLY)), null);
        Draft d = InterviewEngine.draft(a, "AED", TODAY, null, null, false);
        BillDraft rent = d.bills().get(0);
        assertThat(rent.frequency()).isEqualTo(Frequency.CUSTOM);
        assertThat(rent.dates()).extracting(InterviewEngine.DateDraft::dueOn)
                .containsExactly(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 8, 1));
        assertThat(d.bills().get(1).name()).isEqualTo("Gym");
    }

    @Test
    void commission_without_a_careful_month_is_planned_on_three_quarters() {
        Answers a = new Answers(List.of(new Parent("Huda", null)), List.of(), null,
                List.of(new Pay(0, "10000", true, null, 1)), false, null, null, null, null, null, null);
        Draft d = InterviewEngine.draft(a, "AED", TODAY, null, null, false);
        assertThat(d.incomes().get(0).planned().minor()).isEqualTo(750_000);
        assertThat(d.notes()).anyMatch(n -> n.contains("No regular bills"));
    }

    @Test
    void school_fees_follow_the_official_term_dates() {
        assertThat(InterviewEngine.nextTerm(LocalDate.of(2027, 1, 4))).isEqualTo(LocalDate.of(2027, 4, 12));
        assertThat(InterviewEngine.nextTerm(LocalDate.of(2027, 5, 1))).isEqualTo(LocalDate.of(2027, 8, 30));
        assertThat(InterviewEngine.nextYearStart(TODAY)).isEqualTo(LocalDate.of(2027, 8, 30));
        assertThat(InterviewEngine.nextTerm(LocalDate.of(2030, 2, 1))).isEqualTo(LocalDate.of(2030, 4, 5));
    }

    @Test
    void pay_not_in_yet_counts_as_on_its_way_and_unpaid_bills_are_due_now() {
        LocalDate payDay = LocalDate.of(2026, 12, 26);
        Answers a = new Answers(List.of(new Parent("Khaled", null)), List.of(), null,
                List.of(new Pay(0, "30000", false, null, 26, false)), true, "2100", null, "900", "450", null, null,
                "100", "", List.of("UTILITIES"));
        Draft d = InterviewEngine.draft(a, "AED", payDay, null, null, false);
        assertThat(d.incomes().get(0).nextOn()).isEqualTo(payDay);
        assertThat(d.incomes().get(0).note()).contains("isn't in yet");
        assertThat(d.bills()).filteredOn(b -> b.name().equals("DEWA")).first()
                .extracting(BillDraft::nextDueOn).isEqualTo(payDay);
        assertThat(d.bills()).filteredOn(b -> b.name().equals("Car loan")).first()
                .extracting(BillDraft::nextDueOn).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(d.moneyNow().total().minor()).isEqualTo(10_000);

        // The pay is in: the next one is next month
        Answers in = new Answers(a.parents(), List.of(), null, List.of(new Pay(0, "30000", false, null, 26, true)),
                false, null, null, null, null, null, null, null, null, null);
        Draft d2 = InterviewEngine.draft(in, "AED", payDay, null, null, false);
        assertThat(d2.incomes().get(0).nextOn()).isEqualTo(LocalDate.of(2027, 1, 26));
        assertThat(d2.moneyNow()).isNull();
    }

    @Test
    void a_childs_age_is_needed() {
        Answers a = new Answers(List.of(new Parent("Huda", null)), List.of(new Child("Mariam", null, false, null, null)),
                null, List.of(), false, null, null, null, null, null, null);
        assertThatThrownBy(() -> InterviewEngine.draft(a, "AED", TODAY, null, null, false))
                .isInstanceOf(ApiException.class).hasMessageContaining("Mariam's age");
    }
}
