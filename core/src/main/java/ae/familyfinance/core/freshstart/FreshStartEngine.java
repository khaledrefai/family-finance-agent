package ae.familyfinance.core.freshstart;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.plan.CashflowEngine.Due;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * "Start over": the family types what is really in its accounts and cash now, and gets a fresh plan until pay day.
 * Plain Java with no database. The service loads the facts; every amount in the words comes from {@link Money}.
 *
 * <p>The rules:
 * <ol>
 *   <li>What the app expected in an account = the balance last typed, less the payments recorded from it since.
 *       Less than that in the account now is spending the app can't place; more is money it didn't know about.</li>
 *   <li>Must pay before pay day = the bills, reserve gaps and card bills due from tomorrow up to the day before pay
 *       (the same payments "free until pay day" counts).</li>
 *   <li>Pay coming = a pay day that has come but is not in what the parent typed yet (they said "not yet"). It is
 *       added: on pay day morning the salary is still on its way, and the bills after it are what it pays for.</li>
 *   <li>Left to live on = money now + pay coming − must pay, spread over the days until pay day (today included).</li>
 *   <li>The split: each budget's usual share of those days (its monthly budget × days ÷ 30). When that doesn't fit,
 *       groceries, transport, health and home get their share first, and the rest wait.</li>
 * </ol>
 */
public final class FreshStartEngine {

    static final int DAYS_PER_MONTH = 30;
    /** Budgets that come first when money is tight. */
    static final Set<String> ESSENTIAL = Set.of("GROCERIES", "TRANSPORT", "HEALTH", "HOME");
    /** With no budgets set, the whole amount is one line. */
    static final String EVERYDAY = "EVERYDAY";
    private static final long AED_1 = 100;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);

    public enum State { OK, TIGHT, SHORT }

    /** One current account or cash: the balance last typed, payments recorded from it since, and what is there now. */
    public record AccountIn(UUID id, String label, String last4, long lastTypedMinor, LocalDate lastTypedOn,
                            long recordedSinceMinor, long nowMinor) {
    }

    public record BudgetIn(String category, String label, long monthlyMinor) {
    }

    public record Facts(LocalDate today, String currency, LocalDate nextPayOn, String nextPayLabel,
                        List<AccountIn> accounts, List<Due> dues, List<BudgetIn> budgets, long savingsMinor,
                        List<Due> payComing) {

        public Facts(LocalDate today, String currency, LocalDate nextPayOn, String nextPayLabel,
                     List<AccountIn> accounts, List<Due> dues, List<BudgetIn> budgets, long savingsMinor) {
            this(today, currency, nextPayOn, nextPayLabel, accounts, dues, budgets, savingsMinor, List.of());
        }
    }

    public record AccountLine(UUID accountId, String label, String last4, MoneyView lastTyped, LocalDate lastTypedOn,
                              MoneyView recordedSince, MoneyView expected, MoneyView now, MoneyView unplaced,
                              MoneyView extra) {
    }

    public record DueLine(String name, LocalDate on, MoneyView amount, String note) {
    }

    /** {@code usual} is this budget's usual share of the days; {@code amount} is what the fresh plan gives it. */
    public record BudgetLine(String category, String label, boolean essential, MoneyView usual, MoneyView amount) {
    }

    public record Plan(LocalDate today, LocalDate until, LocalDate nextPayOn, String nextPayLabel, int days,
                       List<AccountLine> accounts, MoneyView moneyNow, MoneyView unplaced, MoneyView extra,
                       List<DueLine> payComing, MoneyView payComingTotal, List<DueLine> dues, MoneyView mustPay, MoneyView left, MoneyView perDay, MoneyView perWeek,
                       MoneyView usualTotal, MoneyView spare, MoneyView shortBy, State state, List<BudgetLine> lines,
                       String headline, List<String> notes, List<String> tips) {
    }

    private FreshStartEngine() {
    }

    public static Plan plan(Facts f) {
        String cur = f.currency();
        Money zero = Money.zero(cur);
        LocalDate today = f.today();
        LocalDate payOn = f.nextPayOn() != null && f.nextPayOn().isAfter(today) ? f.nextPayOn() : null;
        LocalDate until = payOn != null ? payOn.minusDays(1) : today.withDayOfMonth(today.lengthOfMonth());
        int days = (int) Math.max(1, ChronoUnit.DAYS.between(today, until) + 1);

        // 1. What we expected, what is there, and the gap
        List<AccountLine> accounts = new ArrayList<>();
        Money now = zero;
        Money unplaced = zero;
        Money extra = zero;
        for (AccountIn a : f.accounts()) {
            Money expected = new Money(a.lastTypedMinor(), cur).minus(new Money(a.recordedSinceMinor(), cur));
            Money actual = new Money(a.nowMinor(), cur);
            Money gap = expected.minus(actual).max(zero);
            Money more = actual.minus(expected).max(zero);
            now = now.plus(actual);
            unplaced = unplaced.plus(gap);
            extra = extra.plus(more);
            accounts.add(new AccountLine(a.id(), a.label(), a.last4(), view(new Money(a.lastTypedMinor(), cur)),
                    a.lastTypedOn(), view(new Money(a.recordedSinceMinor(), cur)), view(expected), view(actual),
                    view(gap), view(more)));
        }

        // 2. What must be paid before pay day
        Money mustPay = zero;
        List<DueLine> dues = new ArrayList<>();
        for (Due d : f.dues()) {
            if (d.on().isAfter(today) && !d.on().isAfter(until) && d.amount().isPositive()) {
                mustPay = mustPay.plus(d.amount());
                dues.add(new DueLine(d.name(), d.on(), view(d.amount()), d.note()));
            }
        }

        // 3. Pay that has come but isn't in the accounts yet
        Money coming = zero;
        List<DueLine> comingLines = new ArrayList<>();
        for (Due d : f.payComing() == null ? List.<Due>of() : f.payComing()) {
            if (!d.on().isAfter(today) && d.amount().isPositive()) {
                coming = coming.plus(d.amount());
                comingLines.add(new DueLine(d.name(), d.on(), view(d.amount()), d.note()));
            }
        }

        // 4. What is left, and the split
        Money left = now.plus(coming).minus(mustPay);
        List<BudgetIn> budgets = f.budgets().stream().filter(b -> b.monthlyMinor() > 0)
                .sorted(Comparator.comparing((BudgetIn b) -> !ESSENTIAL.contains(b.category()))
                        .thenComparing(BudgetIn::monthlyMinor, Comparator.reverseOrder()))
                .toList();
        List<Money> usual = budgets.stream()
                .map(b -> new Money(b.monthlyMinor(), cur).scaled(days, DAYS_PER_MONTH).roundedUpTo(AED_1))
                .toList();
        Money usualTotal = usual.stream().reduce(zero, Money::plus);
        Money spendable = left.max(zero).roundedDownTo(AED_1);
        List<Money> amounts = split(budgets, usual, spendable, zero);
        Money given = amounts.stream().reduce(zero, Money::plus);

        State state = left.isNegative() ? State.SHORT : left.compareTo(usualTotal) >= 0 ? State.OK : State.TIGHT;
        List<BudgetLine> lines = new ArrayList<>();
        if (budgets.isEmpty()) {
            lines.add(new BudgetLine(EVERYDAY, "Everyday spending", true, view(zero), view(spendable)));
            given = spendable;
        } else {
            for (int i = 0; i < budgets.size(); i++) {
                BudgetIn b = budgets.get(i);
                lines.add(new BudgetLine(b.category(), b.label(), ESSENTIAL.contains(b.category()), view(usual.get(i)),
                        view(amounts.get(i))));
            }
        }
        Money spare = spendable.minus(given).max(zero);
        Money shortBy = left.negate().max(zero);
        Money perDay = new Money(Math.floorDiv(spendable.minor(), days), cur).roundedDownTo(AED_1);
        Money perWeek = days >= 7 ? perDay.times(7) : spendable;

        // 5. The words
        String by = payOn != null ? "before " + (f.nextPayLabel() == null ? "pay" : f.nextPayLabel()) + " on " + DAY.format(payOn)
                : "before the month ends";
        String dayWord = days == 1 ? "1 day" : days + " days";
        String have = coming.isPositive() ? now.toDisplay() + " and " + coming.toDisplay() + " of pay on its way"
                : now.toDisplay();
        String headline = switch (state) {
            case SHORT -> "You have " + have + ", but " + mustPay.toDisplay() + " of bills are due " + by
                    + ". You are " + shortBy.toDisplay() + " short.";
            case TIGHT, OK -> "You have " + have + ". After " + mustPay.toDisplay() + " of bills " + by + ", "
                    + spendable.toDisplay() + " is left for " + dayWord + ": about " + perDay.toDisplay() + " a day.";
        };
        List<String> notes = new ArrayList<>();
        if (coming.isPositive()) {
            notes.add("This plan counts " + comingLines.get(0).name() + " of " + coming.toDisplay() + " as on its way. Until it"
                    + " reaches your account, only " + now.max(zero).toDisplay() + " is really there to spend.");
        }
        if (unplaced.isPositive()) {
            notes.add(unplaced.toDisplay() + " left your accounts that the app can't place. It is saved as \"Not sure"
                    + " where\" so this month's numbers are true. It doesn't count against any budget.");
        }
        if (extra.isPositive()) {
            notes.add("You have " + extra.toDisplay() + " more than the app expected, maybe pay or a refund came in."
                    + " The plan uses what you have now.");
        }
        if (state == State.OK && !budgets.isEmpty()) {
            notes.add("That covers your usual budgets for these days" + (spare.isPositive()
                    ? ", with " + spare.toDisplay() + " spare. Keep it as a cushion." : "."));
        } else if (state == State.TIGHT) {
            boolean wantsWait = !budgets.isEmpty() && lines.stream().noneMatch(l -> !l.essential() && l.amount().minor() > 0);
            notes.add("It is less than your usual budgets for these days (" + usualTotal.toDisplay() + "), so "
                    + "groceries, transport, health and home come first" + (wantsWait ? " and the rest wait until pay day." : "."));
        }

        List<String> tips = new ArrayList<>();
        Money savings = new Money(f.savingsMinor(), cur);
        if (state == State.SHORT) {
            if (savings.isPositive()) {
                Money move = shortBy.roundedUpTo(AED_1).min(savings);
                tips.add("Moving " + move.toDisplay() + " from savings would " + (move.compareTo(shortBy) >= 0
                        ? "cover the gap." : "cover part of the gap."));
            }
            if (!dues.isEmpty()) {
                tips.add("Ask about moving a bill's date: " + dues.get(0).name() + " is the first one, on "
                        + DAY.format(dues.get(0).on()) + ".");
            }
            tips.add("Until pay day, spend only on food and getting to work and school.");
        }
        if (state != State.OK) {
            tips.add("Eating out, outings and shopping can wait " + (payOn != null ? "until pay day." : "until next month."));
        }
        tips.add("Add each spend as it happens for the next " + dayWord + ", so the app sees it before the money goes.");
        return new Plan(today, until, payOn, f.nextPayLabel(), days, List.copyOf(accounts), view(now), view(unplaced),
                view(extra), List.copyOf(comingLines), view(coming), List.copyOf(dues), view(mustPay), view(left), view(perDay), view(perWeek), view(usualTotal),
                view(spare), view(shortBy), state, List.copyOf(lines), headline, List.copyOf(notes), List.copyOf(tips));
    }

    /**
     * Shares {@code money} between the budgets: everyone's usual share when it fits; otherwise the essentials' usual
     * share first and the rest of the money to the others by their usual share; when even the essentials don't fit,
     * the essentials share it all. Whole dirhams; the dirhams lost to rounding go to the biggest line in the group.
     */
    static List<Money> split(List<BudgetIn> budgets, List<Money> usual, Money money, Money zero) {
        int n = budgets.size();
        List<Money> out = new ArrayList<>(java.util.Collections.nCopies(n, zero));
        Money total = usual.stream().reduce(zero, Money::plus);
        if (money.compareTo(total) >= 0) {
            return usual;
        }
        List<Integer> essentials = new ArrayList<>();
        List<Integer> others = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            (ESSENTIAL.contains(budgets.get(i).category()) ? essentials : others).add(i);
        }
        Money essentialTotal = essentials.stream().map(usual::get).reduce(zero, Money::plus);
        if (essentials.isEmpty()) {
            share(others, usual, money, out);
        } else if (money.compareTo(essentialTotal) >= 0) {
            essentials.forEach(i -> out.set(i, usual.get(i)));
            share(others, usual, money.minus(essentialTotal), out);
        } else {
            share(essentials, usual, money, out);
        }
        return out;
    }

    private static void share(List<Integer> group, List<Money> usual, Money money, List<Money> out) {
        if (group.isEmpty() || !money.isPositive()) {
            return;
        }
        long weight = group.stream().mapToLong(i -> usual.get(i).minor()).sum();
        if (weight <= 0) {
            return;
        }
        Money given = money.minus(money);
        int biggest = group.get(0);
        for (int i : group) {
            Money part = new Money(Math.multiplyExact(money.minor(), usual.get(i).minor()) / weight, money.currency())
                    .roundedDownTo(AED_1);
            out.set(i, part);
            given = given.plus(part);
            if (usual.get(i).compareTo(usual.get(biggest)) > 0) {
                biggest = i;
            }
        }
        out.set(biggest, out.get(biggest).plus(money.minus(given)));
    }

    // ------------------------------------------------------------------ after the start: how it is going

    /** One budget of a saved fresh plan, and what the parents spent on it since. */
    public record Spent(String category, String label, long amountMinor, long spentMinor) {
    }

    public record ProgressLine(String category, String label, MoneyView amount, MoneyView spent, MoneyView left,
                               MoneyView over, int percent) {
    }

    public record Progress(UUID id, LocalDate startedOn, LocalDate until, int daysLeft, MoneyView left,
                           MoneyView spent, MoneyView leftNow, MoneyView perDayNow, MoneyView unplaced, boolean over,
                           List<ProgressLine> lines, String headline) {
    }

    public static Progress progress(UUID id, LocalDate startedOn, LocalDate until, LocalDate today, String cur,
                                    long leftMinor, long unplacedMinor, List<Spent> lines) {
        Money zero = Money.zero(cur);
        int daysLeft = (int) Math.max(1, ChronoUnit.DAYS.between(today, until) + 1);
        Money planned = new Money(Math.max(0, leftMinor), cur).roundedDownTo(AED_1);
        Money spent = zero;
        List<ProgressLine> out = new ArrayList<>();
        for (Spent s : lines) {
            Money amount = new Money(s.amountMinor(), cur);
            Money sp = new Money(s.spentMinor(), cur);
            spent = spent.plus(sp);
            out.add(new ProgressLine(s.category(), s.label(), view(amount), view(sp), view(amount.minus(sp).max(zero)),
                    view(sp.minus(amount).max(zero)), sp.percentOf(amount.max(new Money(1, cur)))));
        }
        Money leftNow = planned.minus(spent);
        Money perDay = new Money(Math.floorDiv(leftNow.max(zero).minor(), daysLeft), cur).roundedDownTo(AED_1);
        boolean over = leftNow.isNegative();
        String dayWord = daysLeft == 1 ? "today" : "the next " + daysLeft + " days";
        String headline = over
                ? "The fresh plan is " + leftNow.negate().toDisplay() + " over. Keep to food and transport until "
                  + DAY.format(until.plusDays(1)) + "."
                : leftNow.toDisplay() + " left for " + dayWord + ": about " + perDay.toDisplay() + " a day.";
        return new Progress(id, startedOn, until, daysLeft, view(planned), view(spent), view(leftNow), view(perDay),
                view(new Money(unplacedMinor, cur)), over, List.copyOf(out), headline);
    }

    private static MoneyView view(Money m) {
        return MoneyView.of(m);
    }
}
