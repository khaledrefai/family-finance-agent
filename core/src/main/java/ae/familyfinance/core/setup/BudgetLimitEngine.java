package ae.familyfinance.core.setup;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;

/**
 * Whether a family's monthly budgets and pocket money fit what it has: the month's planned income less its bills
 * (the same income and bills the money buckets split). Pure: the service hands in the sums.
 *
 * <ul>
 *   <li>Everything fits what is left after the bills: saved.</li>
 *   <li>Too much, and some of it is eating out, entertainment or pocket money: refused, saying by how much, so the
 *       parent takes it off. A parent's tap can't plan money the family doesn't have.</li>
 *   <li>Too much, but it is all groceries and transport: saved with a warning. Food and getting to work can't wait,
 *       so a family whose bills already take (nearly) all of its income is never left unable to set them.</li>
 * </ul>
 */
public final class BudgetLimitEngine {

    /**
     * {@code room}: income less bills (below zero when the bills take more than the income). {@code needs}: groceries
     * and transport; {@code wants}: eating out, entertainment and pocket money, all a month. {@code over}: how much the
     * total is above the room (zero when it fits). {@code blocked}: the budgets must not be saved; {@code message}
     * says why, or warns when they are saved over the room.
     */
    public record Check(MoneyView income, MoneyView bills, MoneyView room, MoneyView needs, MoneyView wants,
                        MoneyView total, MoneyView over, boolean fits, boolean blocked, String message) {
    }

    private BudgetLimitEngine() {
    }

    public static Check check(Money income, Money bills, Money needs, Money wants) {
        String cur = income.currency();
        Money zero = Money.zero(cur);
        Money room = income.minus(bills);
        Money total = needs.plus(wants);
        Money over = total.minus(room).max(zero);
        boolean fits = !over.isPositive();
        boolean blocked = !fits && wants.isPositive();
        String message;
        if (fits) {
            message = "Your budgets and pocket money come to " + text(total) + " a month, out of " + text(room)
                    + " left after the bills.";
        } else if (blocked && room.minus(needs).isPositive()) {
            message = "Your budgets and pocket money come to " + text(total) + " a month, which is " + text(over)
                    + " more than the " + text(room) + " left after the bills. Take " + text(over)
                    + " off them, from eating out, entertainment or pocket money for example.";
        } else if (blocked) {
            message = (room.isPositive()
                    ? "Groceries and transport already take all of the " + text(room) + " left after the bills"
                    : "The bills take all of the income (" + text(income) + " in, " + text(bills) + " of bills)")
                    + ", so there is nothing left for eating out, entertainment or pocket money. Set those to 0 for now,"
                    + " or check the income and bills in Plan.";
        } else {
            message = "Saved, but groceries and transport come to " + text(total) + " a month, which is " + text(over)
                    + " more than " + (room.isPositive() ? "the " + text(room) + " left after the bills"
                    : "the income leaves after the bills") + ". The month won't add up: check the income and bills in Plan.";
        }
        return new Check(MoneyView.of(income), MoneyView.of(bills), MoneyView.of(room), MoneyView.of(needs),
                MoneyView.of(wants), MoneyView.of(total), MoneyView.of(over), fits, blocked, message);
    }

    /** Whole dirhams in a sentence ("AED 4,593"); the exact amounts stay in the fields. */
    private static String text(Money m) {
        long whole = m.toMajor().setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
        return (whole < 0 ? "-" : "") + m.currency() + " " + String.format(java.util.Locale.ROOT, "%,d", Math.abs(whole));
    }
}
