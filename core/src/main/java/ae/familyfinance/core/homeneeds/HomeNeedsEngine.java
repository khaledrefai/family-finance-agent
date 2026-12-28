package ae.familyfinance.core.homeneeds;

import ae.familyfinance.core.money.Money;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Which postponed home needs fit now. Pure, so the tests can check the order rules without a database.
 * <ul>
 *   <li>The money is what the money engine says is free until the next pay day, after bills and budgets.</li>
 *   <li>Needs are taken in the parents' order. One fits when what is still free covers it; it then counts against
 *       what is free for the ones after it. One that doesn't fit waits, and the next ones are still checked, so a
 *       small need can go ahead of a big one that has to wait.</li>
 *   <li>It fits but leaves less than a tenth of what was free at the start: TIGHT, the same line as for any purchase.</li>
 *   <li>A need with no price yet (no estimate, no search) can't be checked: NO_PRICE.</li>
 * </ul>
 */
public final class HomeNeedsEngine {

    private HomeNeedsEngine() {
    }

    public enum Fit { FITS, TIGHT, WAIT, NO_PRICE }

    /** {@code price}: the best price found, else the parent's estimate; null when there is neither. */
    public record Need(UUID id, Money price) {
    }

    /** {@code freeAfter}: what stays free once this and the fitting ones before it are bought (null unless it fits). */
    public record Checked(UUID id, Fit fit, Money freeAfter) {
    }

    /**
     * @param fitCount how many fit together
     * @param fitTotal what those cost together
     * @param freeLeft what is free once they are bought
     */
    public record Result(List<Checked> needs, int fitCount, Money fitTotal, Money freeLeft) {
    }

    public static Result check(List<Need> needs, Money free) {
        Money left = free;
        Money tight = free.isPositive() ? free.scaled(1, 10) : Money.zero(free.currency());
        Money total = Money.zero(free.currency());
        int count = 0;
        List<Checked> out = new ArrayList<>();
        for (Need n : needs) {
            if (n.price() == null) {
                out.add(new Checked(n.id(), Fit.NO_PRICE, null));
                continue;
            }
            Money after = left.minus(n.price());
            if (after.isNegative()) {
                out.add(new Checked(n.id(), Fit.WAIT, null));
                continue;
            }
            left = after;
            total = total.plus(n.price());
            count++;
            out.add(new Checked(n.id(), after.compareTo(tight) < 0 ? Fit.TIGHT : Fit.FITS, after));
        }
        return new Result(List.copyOf(out), count, total, left);
    }
}
