package ae.familyfinance.core.accounts;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.plan.Schedules;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Forecasts a credit card's next bill from what the family typed in, with no bank link:
 * what was owed on the as-of date, plus card payments logged after it up to the next statement,
 * minus any card payments (transfers into the card) logged after it.
 * A statement that has closed keeps its own due date until that day passes ({@link #closedUnpaid}); only what came
 * after it lands on the next statement ({@link #forecast}).
 */
public final class CardBillEngine {

    public record Card(UUID id, String label, long owedMinor, LocalDate asOf, long limitMinor, int statementDay,
                       int dueDay, String currency) {
    }

    /** A ledger line on this card: a purchase ({@code minor} > 0) or a payment into it ({@code minor} < 0). */
    public record CardLine(LocalDate on, long minor) {
    }

    /**
     * {@code bill}: the forecast statement balance, paid in full on {@code dueOn}.
     * {@code owedNow}: owed today (as typed plus logged since). {@code usedPercent}: owed now as a share of the limit.
     */
    public record Bill(UUID cardId, LocalDate statementOn, LocalDate dueOn, Money bill, Money owedNow, int usedPercent,
                       boolean overLimit) {
    }

    private CardBillEngine() {
    }

    /** The bill of the coming statement, without what is still to pay on the closed one. */
    public static Bill forecast(Card card, List<CardLine> lines, LocalDate today) {
        LocalDate statement = Schedules.nextStatement(today, card.statementDay());
        LocalDate due = Schedules.dueAfter(statement, card.dueDay());
        Money owedNow = new Money(card.owedMinor(), card.currency());
        Money bill = owedNow;
        for (CardLine l : lines) {
            if (!l.on().isAfter(card.asOf())) {
                continue; // already inside the typed balance
            }
            Money amount = new Money(l.minor(), card.currency());
            if (!l.on().isAfter(today)) {
                owedNow = owedNow.plus(amount);
            }
            if (!l.on().isAfter(statement)) {
                bill = bill.plus(amount);
            }
        }
        Money limit = new Money(card.limitMinor(), card.currency());
        bill = bill.minus(closedOwed(card, lines, today)).max(Money.zero(card.currency()));
        owedNow = owedNow.max(Money.zero(card.currency()));
        return new Bill(card.id(), statement, due, bill, owedNow, owedNow.percentOf(limit), owedNow.compareTo(limit) > 0);
    }

    /** The last closed statement's bill, while it still waits to be paid; null if it is paid or its due date has passed. */
    public static Bill closedUnpaid(Card card, List<CardLine> lines, LocalDate today) {
        Money owed = closedOwed(card, lines, today);
        if (!owed.isPositive()) {
            return null;
        }
        LocalDate statement = Schedules.previousStatement(today, card.statementDay());
        Bill next = forecast(card, lines, today);
        return new Bill(card.id(), statement, Schedules.dueAfter(statement, card.dueDay()), owed, next.owedNow(),
                next.usedPercent(), next.overLimit());
    }

    /**
     * What is still to pay on the closed statement. Payments since then come off it first. A balance typed after the
     * statement can't be split for sure, so all of it but the purchases logged since counts as due on the earlier date.
     */
    private static Money closedOwed(Card card, List<CardLine> lines, LocalDate today) {
        LocalDate statement = Schedules.previousStatement(today, card.statementDay());
        Money owed = new Money(card.owedMinor(), card.currency());
        if (Schedules.dueAfter(statement, card.dueDay()).isBefore(today)) {
            return Money.zero(card.currency());
        }
        for (CardLine l : lines) {
            Money amount = new Money(l.minor(), card.currency());
            boolean typedIn = !l.on().isAfter(card.asOf());
            boolean afterStatement = l.on().isAfter(statement);
            if (typedIn && afterStatement && l.minor() > 0) {
                owed = owed.minus(amount);
            } else if (!typedIn && (!afterStatement || l.minor() < 0)) {
                owed = owed.plus(amount);
            }
        }
        return owed.max(Money.zero(card.currency()));
    }

    /** The same forecast with one more purchase on the card today (the card check before buying). */
    public static Bill withPurchase(Card card, List<CardLine> lines, LocalDate today, long purchaseMinor) {
        List<CardLine> plus = new java.util.ArrayList<>(lines);
        plus.add(new CardLine(today.isAfter(card.asOf()) ? today : card.asOf().plusDays(1), purchaseMinor));
        return forecast(card, plus, today);
    }
}
