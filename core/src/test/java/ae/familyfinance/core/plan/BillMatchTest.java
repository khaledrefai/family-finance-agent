package ae.familyfinance.core.plan;

import ae.familyfinance.core.plan.CashflowEngine.CommitmentFact;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BillMatchTest {

    static final LocalDate PAID = LocalDate.of(2026, 12, 26);

    static CommitmentFact bill(String name, CommitmentKind kind, long minor, LocalDate next, boolean estimate) {
        return new CommitmentFact(UUID.randomUUID(), name, kind, minor, Frequency.MONTHLY, next, null, null, 0, estimate,
                List.of());
    }

    @Test
    void rent_paid_early_from_this_months_pay_matches_the_1_january_rent() {
        CommitmentFact rent = bill("Rent", CommitmentKind.RENT, 1_000_000, LocalDate.of(2026, 12, 1), false);
        BillMatch.Match m = BillMatch.find(List.of(rent), Set.of(), PAID, 1_000_000, "the rent", null);
        assertThat(m.commitmentId()).isEqualTo(rent.id());
        assertThat(m.dueOn()).isEqualTo(LocalDate.of(2027, 1, 1));
    }

    @Test
    void a_usual_word_for_the_bill_and_an_estimate_amount_match() {
        CommitmentFact dewa = bill("Water and electricity", CommitmentKind.UTILITY, 90_000, LocalDate.of(2026, 12, 28), true);
        assertThat(BillMatch.find(List.of(dewa), Set.of(), PAID, 112_000, "DEWA bill", null)).isNotNull();
    }

    @Test
    void groceries_or_a_different_amount_match_no_bill() {
        CommitmentFact rent = bill("Rent", CommitmentKind.RENT, 1_000_000, LocalDate.of(2027, 1, 1), false);
        assertThat(BillMatch.find(List.of(rent), Set.of(), PAID, 40_000, "Groceries", "Carrefour")).isNull();
        assertThat(BillMatch.find(List.of(rent), Set.of(), PAID, 400_000, "rent", null)).isNull();
    }

    @Test
    void a_payment_already_marked_paid_is_not_matched_again() {
        CommitmentFact rent = bill("Rent", CommitmentKind.RENT, 1_000_000, LocalDate.of(2027, 1, 1), false);
        assertThat(BillMatch.find(List.of(rent), Set.of(new CashflowEngine.Paid(rent.id(), LocalDate.of(2027, 1, 1))),
                PAID, 1_000_000, "rent", null)).isNull();
    }
}
