package ae.familyfinance.core.accounts;

import ae.familyfinance.core.accounts.CardBillEngine.Bill;
import ae.familyfinance.core.accounts.CardBillEngine.Card;
import ae.familyfinance.core.accounts.CardBillEngine.CardLine;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CardBillEngineTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 25);
    // Owes AED 5,950 as typed yesterday. Statement on the 26th, payment due on the 13th. Limit AED 20,000.
    private static final Card VISA = new Card(UUID.randomUUID(), "Visa", 595_000, TODAY.minusDays(1), 2_000_000, 26, 13, "AED");

    @Test
    void the_bill_is_what_is_owed_plus_purchases_up_to_the_statement() {
        Bill b = CardBillEngine.forecast(VISA, List.of(
                new CardLine(TODAY.minusDays(3), 18_000),   // before the balance was typed: already inside it
                new CardLine(TODAY, 8_500)), TODAY);
        assertThat(b.statementOn()).isEqualTo(LocalDate.of(2026, 10, 26));
        assertThat(b.dueOn()).isEqualTo(LocalDate.of(2026, 11, 13));
        assertThat(b.bill().minor()).isEqualTo(603_500);
        assertThat(b.owedNow().minor()).isEqualTo(603_500);
        assertThat(b.usedPercent()).isEqualTo(30);
        assertThat(b.overLimit()).isFalse();
    }

    @Test
    void a_payment_into_the_card_lowers_the_bill() {
        Bill b = CardBillEngine.forecast(VISA, List.of(new CardLine(TODAY, -200_000)), TODAY);
        assertThat(b.bill().minor()).isEqualTo(395_000);
    }

    @Test
    void a_purchase_today_lands_on_the_coming_bill() {
        Bill b = CardBillEngine.withPurchase(VISA, List.of(), TODAY, 30_000);
        assertThat(b.bill().minor()).isEqualTo(625_000);
    }

    // The statement closed on 26 October and its payment is due on 13 November.
    private static final LocalDate AFTER_STATEMENT = LocalDate.of(2026, 10, 28);

    @Test
    void a_closed_statement_stays_due_on_its_own_date() {
        List<CardLine> lines = List.of(new CardLine(TODAY, 8_500), new CardLine(AFTER_STATEMENT, 10_000));
        Bill open = CardBillEngine.closedUnpaid(VISA, lines, AFTER_STATEMENT);
        assertThat(open.statementOn()).isEqualTo(LocalDate.of(2026, 10, 26));
        assertThat(open.dueOn()).isEqualTo(LocalDate.of(2026, 11, 13));
        assertThat(open.bill().minor()).isEqualTo(603_500);

        Bill next = CardBillEngine.forecast(VISA, lines, AFTER_STATEMENT);
        assertThat(next.dueOn()).isEqualTo(LocalDate.of(2026, 12, 13));
        assertThat(next.bill().minor()).isEqualTo(10_000);
        assertThat(next.owedNow().minor()).isEqualTo(613_500);
    }

    @Test
    void a_payment_after_the_statement_comes_off_the_closed_bill() {
        assertThat(CardBillEngine.closedUnpaid(VISA, List.of(new CardLine(AFTER_STATEMENT, -200_000)), AFTER_STATEMENT)
                .bill().minor()).isEqualTo(395_000);
        assertThat(CardBillEngine.closedUnpaid(VISA, List.of(new CardLine(AFTER_STATEMENT, -595_000)), AFTER_STATEMENT))
                .isNull();
    }

    @Test
    void a_balance_typed_after_the_statement_counts_as_due_on_the_earlier_date() {
        Card typedLater = new Card(VISA.id(), "Visa", 595_000, AFTER_STATEMENT, 2_000_000, 26, 13, "AED");
        List<CardLine> lines = List.of(new CardLine(LocalDate.of(2026, 10, 27), 20_000)); // inside the typed balance
        assertThat(CardBillEngine.closedUnpaid(typedLater, lines, AFTER_STATEMENT).bill().minor()).isEqualTo(575_000);
        assertThat(CardBillEngine.forecast(typedLater, lines, AFTER_STATEMENT).bill().minor()).isEqualTo(20_000);
    }

    @Test
    void no_closed_bill_once_its_due_date_has_passed() {
        assertThat(CardBillEngine.closedUnpaid(VISA, List.of(), TODAY)).isNull();
        assertThat(CardBillEngine.closedUnpaid(VISA, List.of(), LocalDate.of(2026, 11, 13))).isNotNull();
        assertThat(CardBillEngine.closedUnpaid(VISA, List.of(), LocalDate.of(2026, 11, 14))).isNull();
    }

    @Test
    void a_purchase_after_the_statement_lands_on_the_next_bill() {
        Bill b = CardBillEngine.withPurchase(VISA, List.of(), AFTER_STATEMENT, 30_000);
        assertThat(b.dueOn()).isEqualTo(LocalDate.of(2026, 12, 13));
        assertThat(b.bill().minor()).isEqualTo(30_000);
    }
}
