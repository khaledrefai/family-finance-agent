package ae.familyfinance.core.budgets;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.plan.BucketKind;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Planned, spent and left for each money bucket this month, with its budgets underneath: one simple table for the
 * Budgets page. Pure: the service loads the buckets, the budgets and what was paid out. Each payment is counted once:
 * <ul>
 *   <li>Commitments: every bill payment marked paid this month, and payments to pay off a debt.</li>
 *   <li>Everyday: each family budget, and the kids' pocket money given.</li>
 *   <li>Goals and Set aside for investing: money kept, not spent, so there is no spent number.</li>
 *   <li>Fun: payments with no budget (shopping, health, ...), because they come out of spare money.</li>
 *   <li>Giving: charity.</li>
 * </ul>
 */
public final class BucketSpendEngine {

    public static final String CHARITY = "CHARITY";
    public static final String POCKET_MONEY = "POCKET_MONEY";
    public static final String DEBT = "DEBT";

    /** One family budget (or a category with none: {@code limitMinor} null) and what was paid in it this month. */
    public record Cat(String category, String label, Long limitMinor, long spentMinor) {
    }

    /** What the service loaded for one month. {@code planned} holds each bucket's amount from the split. */
    public record In(String monthLabel, boolean confirmed, String currency, Map<BucketKind, Money> planned,
                     List<Cat> cats, long pocketPlannedMinor, long billsPaidMinor, int billsPaidCount,
                     long goalsSavedMinor, long goalsTargetMinor) {
    }

    /**
     * A line under a bucket. {@code planned} is null for spending with no budget; {@code left}/{@code over} are then
     * null too. {@code category} links to its list of payments, or is null.
     */
    public record Row(String category, String label, MoneyView planned, MoneyView spent, MoneyView left,
                      MoneyView over, int percent, String note) {
    }

    /** {@code spent} is null for a bucket that keeps money rather than spends it (goals, set aside for investing). */
    public record BucketLine(BucketKind kind, String label, MoneyView planned, MoneyView spent, MoneyView left,
                             MoneyView over, int percent, String note, List<Row> rows) {
    }

    public record Table(String monthLabel, boolean confirmed, MoneyView planned, MoneyView spent, MoneyView left,
                        List<BucketLine> buckets) {
    }

    private BucketSpendEngine() {
    }

    public static Table table(In in) {
        String cur = in.currency();
        Money zero = Money.zero(cur);
        List<Row> bills = new ArrayList<>(), everyday = new ArrayList<>(), fun = new ArrayList<>(), giving = new ArrayList<>();

        if (in.billsPaidCount() > 0) {
            bills.add(row(null, in.billsPaidCount() == 1 ? "1 bill marked paid" : in.billsPaidCount() + " bills marked paid",
                    null, new Money(in.billsPaidMinor(), cur), null));
        }
        List<Cat> cats = new ArrayList<>(in.cats());
        cats.sort(Comparator.comparing((Cat c) -> c.limitMinor() == null).thenComparing(Cat::spentMinor, Comparator.reverseOrder())
                .thenComparing(Cat::label));
        for (Cat c : cats) {
            Money spent = new Money(c.spentMinor(), cur);
            Money limit = c.limitMinor() == null ? null : new Money(c.limitMinor(), cur);
            if (CHARITY.equals(c.category())) {
                giving.add(row(c.category(), c.label(), limit, spent, null));
            } else if (POCKET_MONEY.equals(c.category()) && limit == null) {
                // Given to the kids: planned is their weekly pocket money as a month
                Money planned = in.pocketPlannedMinor() > 0 ? new Money(in.pocketPlannedMinor(), cur) : null;
                if (planned != null || spent.isPositive()) {
                    everyday.add(row(c.category(), "Kids' pocket money", planned, spent, null));
                }
            } else if (limit != null) {
                everyday.add(row(c.category(), c.label(), limit, spent, null));
            } else if (DEBT.equals(c.category())) {
                if (spent.isPositive()) bills.add(row(c.category(), c.label(), null, spent, null));
            } else if (spent.isPositive()) {
                fun.add(row(c.category(), c.label(), null, spent, "No budget"));
            }
        }
        if (in.pocketPlannedMinor() > 0 && everyday.stream().noneMatch(r -> POCKET_MONEY.equals(r.category()))) {
            everyday.add(row(POCKET_MONEY, "Kids' pocket money", new Money(in.pocketPlannedMinor(), cur), zero, null));
        }

        List<BucketLine> out = new ArrayList<>();
        Money plannedAll = zero, spentAll = zero;
        for (BucketKind kind : BucketKind.values()) {
            Money planned = in.planned().get(kind);
            if (planned == null) {
                continue;
            }
            plannedAll = plannedAll.plus(planned);
            List<Row> rows = switch (kind) {
                case COMMITMENTS -> bills;
                case EVERYDAY -> everyday;
                case FUN -> fun;
                case GIVING -> giving;
                default -> List.of();
            };
            if (kind == BucketKind.GOALS || kind == BucketKind.INVEST_ASIDE) {
                String note = kind == BucketKind.GOALS && in.goalsTargetMinor() > 0
                        ? "Kept, not spent. Saved so far: " + new Money(in.goalsSavedMinor(), cur).toDisplay() + " of "
                          + new Money(in.goalsTargetMinor(), cur).toDisplay() + "."
                        : "Kept apart, not spent.";
                out.add(new BucketLine(kind, kind.label(), MoneyView.of(planned), null, null, null, 0, note, List.of()));
                continue;
            }
            Money spent = zero;
            for (Row r : rows) {
                spent = spent.plus(new Money(r.spent().minor(), cur));
            }
            spentAll = spentAll.plus(spent);
            String note = switch (kind) {
                case COMMITMENTS -> bills.isEmpty() ? "Bills you mark paid, and payments on a debt. None yet this month."
                        : "Bills you marked paid, and payments on a debt.";
                case EVERYDAY -> "Your budgets live here.";
                case FUN -> fun.isEmpty() ? "Spending with no budget comes out of here. None yet."
                        : "Spending with no budget comes out of here.";
                case GIVING -> giving.isEmpty() ? "Charity and sadaqah. None yet." : "Charity and sadaqah.";
                default -> null;
            };
            Row whole = row(null, kind.label(), planned, spent, note);
            out.add(new BucketLine(kind, kind.label(), whole.planned(), whole.spent(), whole.left(), whole.over(),
                    whole.percent(), note, List.copyOf(rows)));
        }
        Money leftAll = plannedAll.minus(spentAll).max(zero);
        return new Table(in.monthLabel(), in.confirmed(), MoneyView.of(plannedAll), MoneyView.of(spentAll),
                MoneyView.of(leftAll), List.copyOf(out));
    }

    static Row row(String category, String label, Money planned, Money spent, String note) {
        if (planned == null) {
            return new Row(category, label, null, MoneyView.of(spent), null, null, 0, note);
        }
        Money zero = Money.zero(spent.currency());
        return new Row(category, label, MoneyView.of(planned), MoneyView.of(spent),
                MoneyView.of(planned.minus(spent).max(zero)), MoneyView.of(spent.minus(planned).max(zero)),
                planned.isPositive() ? spent.percentOf(planned) : (spent.isPositive() ? 100 : 0), note);
    }
}
