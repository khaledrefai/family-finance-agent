package ae.familyfinance.core.overview;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

/**
 * The big picture at the top of a parent's Today: what the family has, what the budgets have used this month, what is
 * saved in goals, and the one thing to do next. Pure: every sum and the choice of the next step are made here, so the
 * web page only shows them.
 */
public final class OverviewEngine {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    /** A bill this close to its date is the next step, ahead of budgets and cards. */
    static final int BILL_SOON_DAYS = 7;

    /** {@code kind}: BANK, CASH or CREDIT_CARD. For a card, {@code balanceMinor} is what is owed. */
    public record AccountIn(String kind, String label, long balanceMinor, boolean cardBillShort, LocalDate cardDueOn,
                            long cardShortByMinor) {
    }

    /** {@code state}: OK, ABOVE_USUAL, HEADING_OVER or OVER, as the budget engine says. */
    public record BudgetIn(String label, String state, long overMinor, String alert) {
    }

    public record GoalIn(String name, long savedMinor, long targetMinor) {
    }

    public record DueIn(String name, LocalDate on, long amountMinor) {
    }

    public record RequestIn(String who, String title, long amountMinor) {
    }

    /** {@code paidOutMinor}: everything paid out this month, budgets or not (charity, pocket money, bills marked paid). */
    public record Facts(LocalDate today, String currency, List<AccountIn> accounts, long paidOutMinor,
                        long budgetSpentMinor, long budgetLimitMinor, List<BudgetIn> budgets, List<GoalIn> goals, Long freeUntilPayMinor,
                        String payPendingName, List<DueIn> duesBeforePay, List<RequestIn> waiting) {
    }

    /**
     * {@code href} is where the step's button goes (an in-page anchor such as "#needs-you" or an app path), or null when
     * nothing needs doing. {@code tone}: "bad" (money is short), "warn" (needs a look soon) or "ok".
     */
    public record NextStep(String kind, String title, String text, String button, String href, String tone) {
    }

    /**
     * {@code have}: banks and cash together; {@code owedOnCards}: what the cards owe (not taken off {@code have}).
     * {@code paidOut}: everything paid out this month; {@code spent}/{@code budgeted}: the part in budgets against all
     * budgets; {@code outsideBudgets}: the rest (charity, pocket money, shopping, bills marked paid). {@code saved}: in the family's goals; that money
     * may sit in the same bank accounts, so it is never added to {@code have}.
     */
    public record Overview(boolean hasBalance, MoneyView have, MoneyView owedOnCards, int cards, MoneyView paidOut,
                           MoneyView outsideBudgets, MoneyView spent,
                           MoneyView budgeted, int spentPercent, boolean overBudget, MoneyView saved,
                           MoneyView savedTarget, int savedPercent, int goals, NextStep next) {
    }

    private OverviewEngine() {
    }

    public static Overview overview(Facts f) {
        String cur = f.currency();
        Money have = Money.zero(cur);
        Money owed = Money.zero(cur);
        int cards = 0;
        boolean hasBalance = false;
        for (AccountIn a : f.accounts()) {
            if ("CREDIT_CARD".equals(a.kind())) {
                owed = owed.plus(new Money(a.balanceMinor(), cur));
                cards++;
            } else {
                have = have.plus(new Money(a.balanceMinor(), cur));
                hasBalance = true;
            }
        }
        Money spent = new Money(f.budgetSpentMinor(), cur);
        Money paidOut = new Money(f.paidOutMinor(), cur);
        Money budgeted = new Money(f.budgetLimitMinor(), cur);
        Money saved = Money.zero(cur);
        Money target = Money.zero(cur);
        for (GoalIn g : f.goals()) {
            saved = saved.plus(new Money(g.savedMinor(), cur));
            target = target.plus(new Money(g.targetMinor(), cur));
        }
        return new Overview(hasBalance, MoneyView.of(have), MoneyView.of(owed), cards, MoneyView.of(paidOut),
                MoneyView.of(paidOut.minus(spent).max(Money.zero(cur))), MoneyView.of(spent),
                MoneyView.of(budgeted), spent.percentOf(budgeted), spent.compareTo(budgeted) > 0 && budgeted.isPositive(),
                MoneyView.of(saved), MoneyView.of(target), saved.percentOf(target), f.goals().size(),
                next(f, hasBalance));
    }

    /**
     * Only one step, the most urgent: a child waiting on an answer, then a missing bank balance, pay to confirm, a short
     * month, a bill in the next week, a card bill that won't be covered, a budget over or heading over, and last a goal.
     */
    static NextStep next(Facts f, boolean hasBalance) {
        String cur = f.currency();
        if (!f.waiting().isEmpty()) {
            RequestIn r = f.waiting().get(0);
            String more = f.waiting().size() > 1 ? " " + (f.waiting().size() - 1) + " more waiting." : "";
            return new NextStep("REQUEST", r.who() + " asks for " + lowerFirst(r.title()),
                    new Money(r.amountMinor(), cur).toDisplay() + ". Approve or decline it below." + more,
                    "See the request", "#needs-you", "warn");
        }
        if (!hasBalance) {
            return new NextStep("BALANCE", "Type today's bank balance",
                    "Then the app can say what you have and what is free until pay day.", "Add a balance",
                    "/parent/money/accounts", "warn");
        }
        if (f.payPendingName() != null) {
            return new NextStep("PAY", "Is " + f.payPendingName() + " in your account yet?",
                    "Say yes once it lands, so the free money is right.", "Check pay", "#pay-arrived", "warn");
        }
        if (f.freeUntilPayMinor() != null && f.freeUntilPayMinor() < 0) {
            return new NextStep("SHORT", "You are " + new Money(-f.freeUntilPayMinor(), cur).toDisplay()
                    + " short until pay day", "The bills before pay day need more than your accounts have.",
                    "See the bills", "/parent/bills", "bad");
        }
        DueIn due = f.duesBeforePay().stream()
                .filter(d -> d.on() != null && !d.on().isAfter(f.today().plusDays(BILL_SOON_DAYS)))
                .min((a, b) -> a.on().compareTo(b.on())).orElse(null);
        if (due != null) {
            return new NextStep("BILL", "Pay " + due.name() + ", " + when(f.today(), due.on()),
                    new Money(due.amountMinor(), cur).toDisplay() + ". Mark it paid once it is done.", "Go to bills",
                    "/parent/bills", "warn");
        }
        AccountIn card = f.accounts().stream().filter(AccountIn::cardBillShort).findFirst().orElse(null);
        if (card != null) {
            return new NextStep("CARD", card.label() + " bill"
                    + (card.cardDueOn() == null ? "" : " due " + card.cardDueOn().format(DAY)) + " is not covered",
                    new Money(card.cardShortByMinor(), cur).toDisplay() + " short. Spend less on the card until then.",
                    "See the card", "/parent/money/accounts", "bad");
        }
        for (String state : List.of("OVER", "HEADING_OVER")) {
            BudgetIn b = f.budgets().stream().filter(x -> state.equals(x.state())).findFirst().orElse(null);
            if (b != null) {
                return new NextStep("BUDGET", state.equals("OVER")
                        ? b.label() + " is over by " + new Money(b.overMinor(), cur).toDisplay()
                        : b.label() + " is heading over",
                        b.alert() != null ? b.alert() : "Go easy on it until the month ends.", "See budgets",
                        "/parent/money/budgets", state.equals("OVER") ? "bad" : "warn");
            }
        }
        GoalIn goal = f.goals().stream().filter(g -> g.targetMinor() > g.savedMinor()).findFirst().orElse(null);
        if (goal != null) {
            return new NextStep("GOAL", "All good. Keep saving for " + goal.name(),
                    new Money(goal.targetMinor() - goal.savedMinor(), cur).toDisplay() + " still to go.", "See the plan",
                    "/parent/plan", "ok");
        }
        return new NextStep("NONE", "Nothing needs you right now", "Bills, budgets and goals are on track.", null, null,
                "ok");
    }

    /** "Football for the park" reads "asks for football for the park"; "PS5 game" and "iPad" stay as they are. */
    static String lowerFirst(String title) {
        if (title == null || title.length() < 2 || !Character.isUpperCase(title.charAt(0))
                || !Character.isLowerCase(title.charAt(1))) {
            return title;
        }
        return Character.toLowerCase(title.charAt(0)) + title.substring(1);
    }

    static String when(LocalDate today, LocalDate on) {
        long days = ChronoUnit.DAYS.between(today, on);
        if (days < 0) return "it was due " + on.format(DAY);
        if (days == 0) return "due today";
        if (days == 1) return "due tomorrow";
        return "due in " + days + " days";
    }
}
