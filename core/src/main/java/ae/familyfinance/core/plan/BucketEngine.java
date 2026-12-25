package ae.familyfinance.core.plan;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.plan.Cashflow.Line;
import ae.familyfinance.core.plan.CashflowEngine.GoalFact;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Money buckets: a month's planned income split on paper into Commitments, Everyday, Goals, Set aside for
 * investing, Fun and Giving. A parent (or the Planner, as a draft) picks each bucket's share; this turns the
 * shares into AED, checks Commitments covers what is due (the Survival number), and lists what is in each bucket.
 * Shares are basis points (4986 = 49.86%) so there are no floats.
 */
public final class BucketEngine {

    public static final int WHOLE = 10_000;
    static final int SUGGESTED_GIVING_BP = 150;
    static final int SUGGESTED_INVEST_BP = 300;
    /**
     * The engine's split keeps at most this share of income as Fun (spare money to enjoy, on top of the budgets);
     * anything left over goes to the goals, or to set aside when there are none. Change the rule here.
     */
    static final int SUGGESTED_FUN_MAX_BP = 1_000;

    public record Share(BucketKind kind, int shareBp, String reason) {
    }

    public record Item(String label, MoneyView amount, int shareBp, Tier tier, String tierLabel, String note) {
    }

    /**
     * {@code needed}: what the family's own numbers say this bucket has to hold (commitments due, budgets, goal
     * savings); null where nothing is needed. {@code fromBp}/{@code toBp} place the bucket on the income bar.
     */
    public record Bucket(BucketKind kind, String label, String about, int shareBp, MoneyView amount, int fromBp,
                         int toBp, MoneyView needed, MoneyView shortBy, String reason, List<Item> items) {
    }

    public record TierLine(Tier tier, String label, int goals, MoneyView left, MoneyView monthly) {
    }

    public record Buckets(UUID planId, RecordStatus status, String proposedBy, String month, MoneyView income,
                          List<Bucket> buckets, MoneyView survivalNeeded, boolean survivalCovered,
                          List<TierLine> tiers, List<String> warnings) {
    }

    /** The facts a split is checked against, from the cash-flow engine. */
    /**
     * {@code commitmentsDue}: what the Commitments bucket has to hold. {@code shortPayments}: payments that come
     * before their reserve is full and are not in it (they are paid from money the family already has), told plainly.
     */
    public record Needs(Money income, Money commitmentsDue, List<Line> commitmentLines, Money everyday,
                        List<Line> everydayLines, Money goalSaving, List<GoalFact> goals, Money[] goalMonthly,
                        List<CashflowEngine.ShortPayment> shortPayments) {

        public Needs(Money income, Money commitmentsDue, List<Line> commitmentLines, Money everyday,
                     List<Line> everydayLines, Money goalSaving, List<GoalFact> goals, Money[] goalMonthly) {
            this(income, commitmentsDue, commitmentLines, everyday, everydayLines, goalSaving, goals, goalMonthly, List.of());
        }
    }

    private BucketEngine() {
    }

    /**
     * Turns shares into AED with the largest-remainder rule, so the buckets add up to the income exactly.
     * When the income is a whole number of dirhams, so is every bucket (AED 14,711, not AED 14,710.80).
     */
    public static Map<BucketKind, Money> amounts(Money income, List<Share> shares) {
        long unit = income.minor() % 100 == 0 ? 100 : 1;
        Map<BucketKind, Money> out = new EnumMap<>(BucketKind.class);
        long total = income.minor() / unit;
        long given = 0;
        List<long[]> remainders = new ArrayList<>(); // [kind ordinal, remainder]
        for (Share s : shares) {
            long product = Math.multiplyExact(total, (long) s.shareBp());
            long base = product / WHOLE;
            out.put(s.kind(), new Money(base * unit, income.currency()));
            given += base;
            remainders.add(new long[]{s.kind().ordinal(), product % WHOLE});
        }
        remainders.sort(Comparator.comparingLong((long[] r) -> r[1]).reversed().thenComparingLong(r -> r[0]));
        long left = shares.stream().mapToInt(Share::shareBp).sum() == WHOLE ? total - given : 0;
        for (int k = 0; left > 0 && !remainders.isEmpty(); k = (k + 1) % remainders.size()) {
            BucketKind kind = BucketKind.values()[(int) remainders.get(k)[0]];
            out.put(kind, out.get(kind).plus(new Money(unit, income.currency())));
            left--;
        }
        return out;
    }

    /** The smallest share (rounded up) that holds {@code amount} of {@code income}. */
    public static int minShare(Money amount, Money income) {
        if (!income.isPositive()) {
            return WHOLE;
        }
        // Same unit as amounts(): in whole dirhams, the need is rounded up so the floored bucket still covers it
        long unit = income.minor() % 100 == 0 ? 100 : 1;
        long need = Math.ceilDiv(Math.max(0, amount.minor()), unit);
        return (int) Math.min(WHOLE, Math.ceilDiv(Math.multiplyExact(need, (long) WHOLE), income.minor() / unit));
    }

    /**
     * Why a split can't be saved, or an empty list. Every share is 0 to 100%, no bucket twice, they add up to
     * 100%, and Commitments holds at least what is due.
     */
    public static List<String> problems(List<Share> shares, Needs needs) {
        List<String> problems = new ArrayList<>();
        EnumMap<BucketKind, Integer> seen = new EnumMap<>(BucketKind.class);
        int sum = 0;
        for (Share s : shares) {
            if (s.shareBp() < 0 || s.shareBp() > WHOLE) {
                problems.add(s.kind().label() + " must be between 0% and 100%");
            }
            if (seen.put(s.kind(), s.shareBp()) != null) {
                problems.add(s.kind().label() + " is listed twice");
            }
            sum += s.shareBp();
        }
        if (sum != WHOLE) {
            problems.add("The shares add up to " + percent(sum) + ", not 100%");
        }
        int need = minShare(needs.commitmentsDue(), needs.income());
        int commitments = seen.getOrDefault(BucketKind.COMMITMENTS, 0);
        if (commitments < need) {
            problems.add("Commitments needs at least " + percent(need) + " to cover "
                    + MoneyView.of(needs.commitmentsDue()).text() + " due this month");
        }
        return problems;
    }

    /**
     * The engine's own split (the Planner drafts with it too): cover bills, budgets and goal savings first, then 1.5%
     * giving and 3% set aside for investing if there is room. Fun keeps up to 10% of the income; the rest goes to the
     * goals so they fill sooner (or to set aside when the family has no goal yet). A parent can change any of it.
     */
    public static List<Share> suggestion(Needs needs) {
        int c = minShare(needs.commitmentsDue(), needs.income());
        int e = Math.min(WHOLE - c, minShare(needs.everyday(), needs.income()));
        int g = Math.min(WHOLE - c - e, minShare(needs.goalSaving(), needs.income()));
        int rest = WHOLE - c - e - g;
        int give = Math.min(rest, SUGGESTED_GIVING_BP);
        int invest = Math.min(rest - give, SUGGESTED_INVEST_BP);
        int fun = Math.min(rest - give - invest, SUGGESTED_FUN_MAX_BP);
        int extra = rest - give - invest - fun;
        boolean goals = !needs.goals().isEmpty();
        String goalReason = g > 0 ? "Covers " + MoneyView.of(needs.goalSaving()).text() + " of goal saving" : "No goal saving yet";
        if (extra > 0 && goals) {
            goalReason = (g > 0 ? goalReason + ", plus" : "Holds") + " the money left after the rest, so the goals fill sooner";
            g += extra;
        } else if (extra > 0) {
            invest += extra;
        }
        return List.of(
                new Share(BucketKind.COMMITMENTS, c, "Covers " + MoneyView.of(needs.commitmentsDue()).text() + " of this month's bills"),
                new Share(BucketKind.EVERYDAY, e, "Covers the budgets, " + MoneyView.of(needs.everyday()).text() + " a month"),
                new Share(BucketKind.GOALS, g, goalReason),
                new Share(BucketKind.INVEST_ASIDE, invest, invest > 0 ? (extra > 0 && !goals
                        ? "Kept apart for the long term, with the money left after the rest" : "A small amount kept apart for the long term")
                        : "No room this month"),
                new Share(BucketKind.FUN, fun, fun > 0 ? "Spare money to enjoy, on top of the budgets" : "No room this month"),
                new Share(BucketKind.GIVING, give, give > 0 ? "Optional. Turn it off any time" : "No room this month"));
    }

    /**
     * The family's bills, income or budgets changed after a split was confirmed (a new loan, a pay rise, a bill that
     * ended). The split is fitted to the new numbers: Commitments holds exactly what the bills now need, Everyday is
     * raised if the budgets no longer fit, and the other buckets keep their shares. Money needed comes from Fun first,
     * then set aside for investing, then giving, then goals. Money freed (a loan paid off) follows the suggestion's
     * rule: Fun up to 10% of the income, the rest to the goals (or set aside when there is no goal). On a split the
     * parent typed by hand, Fun gets the rest, as it did when they typed it. Returns null when the split already
     * fits, so nothing needs saving.
     */
    public static List<Share> refit(List<Share> shares, Needs needs, boolean byParent) {
        EnumMap<BucketKind, Integer> bp = new EnumMap<>(BucketKind.class);
        for (BucketKind kind : BucketKind.values()) {
            bp.put(kind, 0);
        }
        shares.forEach(s -> bp.put(s.kind(), s.shareBp()));
        int c = minShare(needs.commitmentsDue(), needs.income());
        int e = Math.max(bp.get(BucketKind.EVERYDAY), Math.min(WHOLE - c, minShare(needs.everyday(), needs.income())));
        e = Math.min(e, WHOLE - c);
        if (c == bp.get(BucketKind.COMMITMENTS) && e == bp.get(BucketKind.EVERYDAY)
                && bp.values().stream().mapToInt(Integer::intValue).sum() == WHOLE) {
            return null;
        }
        bp.put(BucketKind.COMMITMENTS, c);
        bp.put(BucketKind.EVERYDAY, e);
        int over = bp.values().stream().mapToInt(Integer::intValue).sum() - WHOLE;
        if (over < 0) {
            int freed = -over;
            int toFun = byParent ? freed : Math.min(freed, Math.max(0, SUGGESTED_FUN_MAX_BP - bp.get(BucketKind.FUN)));
            bp.put(BucketKind.FUN, bp.get(BucketKind.FUN) + toFun);
            BucketKind rest = needs.goals().isEmpty() ? BucketKind.INVEST_ASIDE : BucketKind.GOALS;
            bp.put(rest, bp.get(rest) + freed - toFun);
        }
        for (BucketKind from : List.of(BucketKind.FUN, BucketKind.INVEST_ASIDE, BucketKind.GIVING, BucketKind.GOALS)) {
            int take = Math.min(Math.max(0, over), bp.get(from));
            bp.put(from, bp.get(from) - take);
            over -= take;
        }
        Map<BucketKind, String> old = new EnumMap<>(BucketKind.class);
        shares.forEach(s -> old.put(s.kind(), s.reason()));
        List<Share> out = new ArrayList<>();
        for (BucketKind kind : BucketKind.values()) {
            int share = bp.get(kind);
            String reason = switch (kind) {
                case COMMITMENTS -> "Covers " + MoneyView.of(needs.commitmentsDue()).text() + " of bills a month";
                case EVERYDAY -> "Covers the budgets, " + MoneyView.of(needs.everyday()).text() + " a month";
                default -> share == 0 ? "No room this month"
                        : java.util.Objects.requireNonNullElse(old.get(kind), "Set by a parent");
            };
            out.add(new Share(kind, share, reason));
        }
        return out;
    }

    /**
     * A parent's split typed in AED: each bucket gets the smallest share that holds what was typed, and Fun gets
     * what is left. The caller checks first that the amounts don't add up to more than the income; if rounding the
     * shares up takes Fun below zero, the overflow (a basis point or two) comes off the biggest bucket after
     * Commitments, so Commitments always stays covered.
     */
    public static List<Share> fromAmounts(Money income, Map<BucketKind, Money> amounts) {
        EnumMap<BucketKind, Integer> bp = new EnumMap<>(BucketKind.class);
        for (BucketKind kind : BucketKind.values()) {
            if (kind != BucketKind.FUN) {
                bp.put(kind, minShare(amounts.getOrDefault(kind, Money.zero(income.currency())), income));
            }
        }
        int over = bp.values().stream().mapToInt(Integer::intValue).sum() - WHOLE;
        while (over > 0) {
            BucketKind biggest = bp.entrySet().stream().filter(e -> e.getKey() != BucketKind.COMMITMENTS && e.getValue() > 0)
                    .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(BucketKind.COMMITMENTS);
            int take = Math.min(over, bp.get(biggest));
            bp.put(biggest, bp.get(biggest) - take);
            over -= take;
            if (take == 0) {
                break;
            }
        }
        int fun = WHOLE - bp.values().stream().mapToInt(Integer::intValue).sum();
        List<Share> shares = new ArrayList<>();
        for (BucketKind kind : BucketKind.values()) {
            if (kind == BucketKind.FUN) {
                shares.add(new Share(kind, Math.max(0, fun), "What is left after the rest"));
            } else {
                int share = bp.get(kind);
                shares.add(new Share(kind, share, share > 0 ? "Set by a parent" : "Nothing this month"));
            }
        }
        return shares;
    }

    public static Buckets view(UUID planId, RecordStatus status, String proposedBy, String month, List<Share> shares,
                               Needs needs) {
        Money income = needs.income();
        String cur = income.currency();
        Map<BucketKind, Money> amounts = amounts(income, shares);
        Map<BucketKind, Share> byKind = new EnumMap<>(BucketKind.class);
        shares.forEach(s -> byKind.put(s.kind(), s));

        List<Bucket> buckets = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int from = 0;
        for (BucketKind kind : BucketKind.values()) {
            Share s = byKind.get(kind);
            if (s == null) {
                continue;
            }
            Money amount = amounts.get(kind);
            int to = from + s.shareBp();
            Money needed = switch (kind) {
                case COMMITMENTS -> needs.commitmentsDue();
                case EVERYDAY -> needs.everyday();
                case GOALS -> needs.goalSaving();
                default -> null;
            };
            Money shortBy = needed == null ? Money.zero(cur) : needed.minus(amount).max(Money.zero(cur));
            if (shortBy.isPositive()) {
                warnings.add(shortLine(kind, amount, needed, shortBy));
            }
            buckets.add(new Bucket(kind, kind.label(), kind.about(), s.shareBp(), MoneyView.of(amount), from, to,
                    needed == null ? null : MoneyView.of(needed), MoneyView.of(shortBy), s.reason(),
                    items(kind, amount, needs)));
            from = to;
        }

        Money survival = needs.commitmentsDue().plus(needs.everyday());
        Money survivalHeld = amounts.getOrDefault(BucketKind.COMMITMENTS, Money.zero(cur))
                .plus(amounts.getOrDefault(BucketKind.EVERYDAY, Money.zero(cur)));
        boolean covered = survivalHeld.compareTo(survival) >= 0;
        if (!covered) {
            warnings.add(0, "This split doesn't cover the basics. This month's bills and the budgets need "
                    + MoneyView.of(survival).text() + ", and it gives them " + MoneyView.of(survivalHeld).text() + ".");
        }
        for (CashflowEngine.ShortPayment p : needs.shortPayments()) {
            warnings.add(p.name() + " (" + MoneyView.of(p.amount()).text() + ") is due on "
                    + p.on().format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH))
                    + ", before monthly saving can cover it. " + MoneyView.of(p.shortBy()).text()
                    + " of it has to come from money you already have, such as savings. It is not taken from this split.");
        }
        return new Buckets(planId, status, proposedBy, month, MoneyView.of(income), buckets, MoneyView.of(survival),
                covered, tiers(needs), warnings);
    }

    /** A bucket that holds less than the family's own numbers need, in plain words. */
    static String shortLine(BucketKind kind, Money amount, Money needed, Money shortBy) {
        String has = MoneyView.of(amount).text();
        String need = MoneyView.of(needed).text();
        String gap = MoneyView.of(shortBy).text();
        return switch (kind) {
            case COMMITMENTS -> "This month's bills come to " + need + ", but this split puts " + has
                    + " towards them, " + gap + " too little.";
            case EVERYDAY -> "Your budgets and pocket money come to " + need + " a month, but this split gives everyday "
                    + "spending " + has + ", " + gap + " too little.";
            case GOALS -> "The goal saving you picked is " + need + " a month, but this split gives goals " + has
                    + ", " + gap + " too little.";
            default -> kind.label() + " gets " + has + " but needs " + need + ", " + gap + " too little.";
        };
    }

    private static List<Item> items(BucketKind kind, Money amount, Needs needs) {
        List<Item> items = new ArrayList<>();
        switch (kind) {
            case COMMITMENTS -> needs.commitmentLines().forEach(l -> items.add(item(l.label(), l.amount(), amount, null, l.note())));
            case EVERYDAY -> needs.everydayLines().forEach(l -> items.add(item(l.label(), l.amount(), amount, null, null)));
            case GOALS -> {
                for (int k = 0; k < needs.goals().size(); k++) {
                    GoalFact g = needs.goals().get(k);
                    Money monthly = needs.goalMonthly()[k];
                    String note = MoneyView.of(new Money(g.savedMinor(), amount.currency())).text() + " of "
                            + MoneyView.of(new Money(g.targetMinor(), amount.currency())).text() + " saved"
                            + (monthly.isPositive() ? "" : ", not funded yet");
                    items.add(item(g.name(), MoneyView.of(monthly), amount, g.tier(), note));
                }
                Money extra = amount.minus(needs.goalSaving());
                if (!needs.goals().isEmpty() && extra.isPositive()) {
                    items.add(item("Extra this month", MoneyView.of(extra), amount, null,
                            "Left after the rest. It goes to the goals in order, so they fill sooner"));
                }
            }
            case INVEST_ASIDE -> items.add(item("Set aside this month", MoneyView.of(amount), amount, null,
                    "Education only: the app never names a fund or product"));
            case FUN -> items.add(item("Spare money to enjoy", MoneyView.of(amount), amount, null,
                    "On top of the eating out and entertainment budgets"));
            case GIVING -> items.add(item("Charity and sadaqah", MoneyView.of(amount), amount, null, null));
        }
        return items;
    }

    private static Item item(String label, MoneyView value, Money bucket, Tier tier, String note) {
        int share = bucket.isPositive() ? (int) Math.min(WHOLE, new Money(value.minor(), bucket.currency())
                .scaled(WHOLE, bucket.minor()).minor()) : 0;
        return new Item(label, value, share, tier, tier == null ? null : tier.label(), note);
    }

    private static List<TierLine> tiers(Needs needs) {
        List<TierLine> out = new ArrayList<>();
        String cur = needs.income().currency();
        for (Tier t : Tier.values()) {
            int count = 0;
            Money left = Money.zero(cur);
            Money monthly = Money.zero(cur);
            for (int k = 0; k < needs.goals().size(); k++) {
                GoalFact g = needs.goals().get(k);
                if (g.tier() == t) {
                    count++;
                    left = left.plus(new Money(Math.max(0, g.targetMinor() - g.savedMinor()), cur));
                    monthly = monthly.plus(needs.goalMonthly()[k]);
                }
            }
            out.add(new TierLine(t, t.label(), count, MoneyView.of(left), MoneyView.of(monthly)));
        }
        return out;
    }

    /** 4986 as "49.86%", 5000 as "50%", 4950 as "49.5%". Text only, no floating point. */
    static String percent(int bp) {
        String frac = String.format(java.util.Locale.ROOT, "%02d", bp % 100).replaceAll("0$", "");
        return bp / 100 + (bp % 100 == 0 ? "" : "." + frac) + "%";
    }
}
