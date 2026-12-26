package ae.familyfinance.core.requests;

import ae.familyfinance.core.accounts.AccountService;
import ae.familyfinance.core.accounts.AccountService.CardCheck;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.plan.Cashflow;
import ae.familyfinance.core.plan.MoneyFacts;
import ae.familyfinance.core.plan.MoneyFacts.Snapshot;
import ae.familyfinance.core.rules.RuleEngine;
import ae.familyfinance.core.rules.RuleEngine.Ask;
import ae.familyfinance.core.rules.RuleEngine.Hit;
import ae.familyfinance.core.rules.RuleEngine.Outcome;
import ae.familyfinance.core.rules.RuleKind;
import ae.familyfinance.core.rules.RuleService;
import ae.familyfinance.core.spend.SpendCategory;
import ae.familyfinance.core.wallet.WalletService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * "Can we afford it, and is it allowed?" worked out by the core: the money engine for the money, the
 * {@link RuleEngine} for the family rules (blocked kinds of thing, allergens, limits, the monthly cap).
 * The Gatekeeper agent only puts these facts into words; every number it may say is in {@link Assessment#facts()}.
 */
@Service
public class AffordabilityService {

    /** Bump when the shape or the rules of the assessment change, so old stored ones can be told apart. */
    public static final int VERSION = 2;

    /** For a child paying from their wallet the wallet decides; otherwise free cash until pay day and the card bill. */
    public enum Verdict {
        /** Free cash until pay day covers it with room to spare. */
        FITS,
        /** It fits, but leaves less than a tenth of what is free until pay day. */
        TIGHT,
        /** Free cash until pay day does not cover it. */
        DOES_NOT_FIT
    }

    /**
     * For a child: their demo wallet and what this does to it, and the price in weeks of their own pocket money, so a
     * kid can see what a want really costs. {@code weeksOfPocket} is the whole price; {@code weeksToSave} is what their
     * jar and wallet don't cover yet (0 when they do). Both null when no weekly pocket money is set.
     */
    public record KidSide(UUID memberId, String name, MoneyView wallet, boolean walletCovers, MoneyView walletAfter,
                          String jarName, MoneyView jar, MoneyView pocketWeekly, Integer weeksOfPocket,
                          Integer weeksToSave) {
    }

    /**
     * The family rules checked for a child's request. {@code outcome} BLOCKED means it can't be bought;
     * NEEDS_PARENT means a parent decides; OK means no rule said anything. Empty for a parent's own spending.
     */
    public record RuleCheck(Outcome outcome, List<Hit> hits) {
    }

    public record Assessment(int version, MoneyView amount, Verdict verdict, MoneyView freeUntilPay,
                             LocalDate nextIncomeOn, MoneyView freeAfter, String nextCommitment,
                             boolean needsParent, boolean blocked, MoneyView approvalLimit, KidSide kid,
                             RuleCheck rules, CardCheck card, List<String> facts) {

        /** What a child may see: their wallet and their family rules, never the family's free cash. */
        public Assessment forChild() {
            List<String> own = new ArrayList<>();
            own.add(facts.get(0));
            facts.stream().filter(f -> f.contains("wallet") || f.contains("pocket money") || f.startsWith("A parent says yes") || f.startsWith(RULE))
                    .map(f -> kid == null ? f : toYou(f, kid.name()))
                    .forEach(own::add);
            Verdict v = kid != null && kid.walletCovers() ? Verdict.FITS : Verdict.DOES_NOT_FIT;
            return new Assessment(version, amount, v, null, null, null, null, needsParent, blocked, approvalLimit, kid,
                    rules, null, List.copyOf(own));
        }
    }

    /**
     * The child reads about themselves as "you": "Adam must not have peanuts" becomes "you must not have peanuts",
     * "Layla's wallet has" becomes "Your wallet has". The rule's own name ("No peanuts for Adam") stays as written.
     */
    static String toYou(String fact, String name) {
        int at = fact.startsWith(RULE) ? fact.indexOf(". ") + 2 : 0;
        if (at < 2) {
            at = 0;
        }
        String head = fact.substring(0, at);
        String rest = fact.substring(at)
                .replace(name + " must not", "you must not")
                .replace(name + " has a ", "you have a ")
                .replace(name + "'s ", "your ");
        if (rest.startsWith("your ")) {
            rest = "Your " + rest.substring(5);
        }
        return head + rest;
    }

    /** Every fact about a family rule starts with this, so the child's view can keep them. */
    static final String RULE = "Family rule: ";

    private final MoneyFacts moneyFacts;
    private final AccountService accounts;
    private final RuleService rules;
    private final JdbcClient db;
    private final WalletService wallets;

    public AffordabilityService(MoneyFacts moneyFacts, AccountService accounts, RuleService rules, JdbcClient db,
                                WalletService wallets) {
        this.wallets = wallets;
        this.moneyFacts = moneyFacts;
        this.accounts = accounts;
        this.rules = rules;
        this.db = db;
    }

    @Transactional(readOnly = true)
    public Assessment assess(CurrentMember me, UUID requesterId, long amountMinor, UUID paidFromAccountId) {
        return assess(me, requesterId, amountMinor, paidFromAccountId, null, null);
    }

    /**
     * Assesses {@code amountMinor} for {@code requesterId} (null = the caller). A child can only assess their own
     * spending; {@code paidFromAccountId} is a parent's card or account, which adds the card-bill check.
     * {@code text} (the name or product text) and {@code category} are what the family rules are checked against.
     */
    @Transactional(readOnly = true)
    public Assessment assess(CurrentMember me, UUID requesterId, long amountMinor, UUID paidFromAccountId,
                             String text, SpendCategory category) {
        UUID who = requesterId == null ? me.memberId() : requesterId;
        if (!me.isParent() && !who.equals(me.memberId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "You can only check your own spending");
        }
        if (!me.isParent() && paidFromAccountId != null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can pick a card or account");
        }
        Member member = db.sql("SELECT display_name, role FROM member WHERE id = ? AND family_id = ?")
                .params(who, me.familyId())
                .query((rs, n) -> new Member(rs.getString(1), "CHILD".equals(rs.getString(2)))).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Member not found"));

        Snapshot s = moneyFacts.load(me.familyId());
        String cur = s.currency();
        Money amount = new Money(amountMinor, cur);
        Cashflow flow = s.engine().summary();
        Money free = new Money(flow.untilNextIncome().free().minor(), cur);
        Money after = free.minus(amount);
        Verdict verdict = after.isNegative() ? Verdict.DOES_NOT_FIT
                : after.compareTo(free.scaled(1, 10)) < 0 ? Verdict.TIGHT : Verdict.FITS;

        List<String> facts = new ArrayList<>();
        String amountText = MoneyView.of(amount).text();
        facts.add("It costs " + amountText + ".");
        Cashflow.UntilNextIncome u = flow.untilNextIncome();
        boolean payNotIn = u != null && u.payPending() != null && !u.payPending().isEmpty();
        String until = payNotIn ? "Free now, while " + u.payPending().get(0).name() + " isn't in the account yet: "
                : u == null || u.nextIncomeOn() == null ? "Free now: "
                : "Free until pay day on " + day(u.nextIncomeOn()) + ": ";
        facts.add(free.isNegative()
                ? "Nothing is free " + (flow.untilNextIncome().nextIncomeOn() == null ? "now" : "until pay day on "
                        + day(flow.untilNextIncome().nextIncomeOn())) + ": bills and budgets already need "
                        + MoneyView.of(free.negate()).text() + " more than there is."
                : until + MoneyView.of(free).text() + (after.isNegative()
                ? ". That is " + MoneyView.of(after.negate()).text() + " less than this costs."
                : ", and " + MoneyView.of(after).text() + " after this."));
        if (payNotIn && u.freeAfterPay() != null) {
            facts.add("Once " + u.payPending().get(0).name() + " is in, " + u.freeAfterPay().text()
                    + " is free until pay day on " + day(u.nextIncomeOn()) + ".");
        }
        String next = null;
        if (flow.nextCommitment() != null) {
            Cashflow.Upcoming c = flow.nextCommitment();
            next = c.name() + " " + c.amount().text() + (c.daysLeft() <= 1 ? " tomorrow" : " in " + c.daysLeft() + " days");
            facts.add("Next bill: " + next + ".");
        }

        KidSide kid = null;
        RuleCheck ruleCheck = null;
        Money limit = null;
        boolean needsParent = false;
        boolean blocked = false;
        if (member.child()) {
            // The goal jar it was saved for pays first, then the wallet
            WalletService.Cover c = wallets.cover(me.familyId(), who, text, amountMinor);
            Money wallet = new Money(c.walletBalanceMinor(), cur);
            boolean covers = c.covers();
            MoneyView jar = c.jar() == null ? null : MoneyView.of(new Money(c.jarMinor(), cur));
            long weekly = wallets.weeklyPocketMinor(me.familyId(), who);
            long shortMinor = Math.max(0, c.walletMinor() - c.walletBalanceMinor());
            Integer weeksOfPocket = weekly > 0 ? (int) weeksFor(amountMinor, weekly) : null;
            Integer weeksToSave = weekly > 0 ? (int) weeksFor(shortMinor, weekly) : null;
            kid = new KidSide(who, member.name(), MoneyView.of(wallet), covers,
                    MoneyView.of(wallet.minus(new Money(c.walletMinor(), cur))), c.jar() == null ? null : c.jar().name(), jar,
                    weekly > 0 ? MoneyView.of(new Money(weekly, cur)) : null, weeksOfPocket, weeksToSave);
            if (c.jar() != null) {
                facts.add(member.name() + "'s " + c.jar().name().toLowerCase(java.util.Locale.ROOT) + " jar has "
                          + jar.text() + " and the wallet " + MoneyView.of(wallet).text() + (covers
                        ? ": together enough for this, and the jar is used first."
                        : ": together " + MoneyView.of(new Money(c.walletMinor() - c.walletBalanceMinor(), cur)).text() + " short."));
            } else {
                facts.add(member.name() + "'s wallet has " + MoneyView.of(wallet).text() + (covers
                        ? ", enough for this."
                        : ", " + MoneyView.of(amount.minus(wallet)).text() + " short."));
            }
            if (weeksOfPocket != null) {
                facts.add("That is " + weeks(weeksOfPocket) + " of " + member.name() + "'s pocket money"
                          + (weeksToSave != null && weeksToSave > 0 ? ", and " + weeks(weeksToSave) + " more saving would cover it." : "."));
            }

            RuleEngine.Result r = RuleEngine.check(rules.activeFor(me.familyId(), who),
                    new Ask(amountMinor, category, text), rules.spentBy(me.familyId(), who), member.name(), cur);
            ruleCheck = new RuleCheck(r.outcome(), r.hits());
            limit = r.approvalLimit();
            blocked = r.blocked();
            // With no approval limit set, a parent says yes to everything
            needsParent = !blocked && (!covers || limit == null || r.outcome() != Outcome.OK);
            if (limit != null) {
                facts.add("A parent says yes to anything over " + MoneyView.of(limit).text() + ".");
            }
            r.hits().stream().filter(h -> h.outcome() != Outcome.OK && h.kind() != RuleKind.APPROVAL_LIMIT)
                    .forEach(h -> facts.add(RULE + h.rule() + ". " + h.detail()));
        }

        CardCheck card = paidFromAccountId == null ? null : accounts.cardCheck(s, paidFromAccountId, amountMinor);
        if (card != null) {
            facts.add(card.line());
        }
        if (kid != null && paidFromAccountId == null) {
            // Paid from the child's own demo wallet: the wallet decides, the family's cash is shown for context
            verdict = kid.walletCovers() ? Verdict.FITS : Verdict.DOES_NOT_FIT;
        } else if (card != null && !card.fits()) {
            verdict = Verdict.DOES_NOT_FIT;
        }
        return new Assessment(VERSION, MoneyView.of(amount), verdict, MoneyView.of(free),
                flow.untilNextIncome().nextIncomeOn(), MoneyView.of(after), next, needsParent, blocked,
                limit == null ? null : MoneyView.of(limit), kid, ruleCheck, card, List.copyOf(facts));
    }

    private static String day(LocalDate d) {
        return d.getDayOfMonth() + " " + d.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH);
    }

    private record Member(String name, boolean child) {
    }

    /** Whole weeks of pocket money for an amount, rounded up: 130 dirhams at 60 a week is 3 weeks. */
    static long weeksFor(long amountMinor, long weeklyMinor) {
        return amountMinor <= 0 ? 0 : (amountMinor + weeklyMinor - 1) / weeklyMinor;
    }

    private static String weeks(int n) {
        return n == 1 ? "about 1 week" : "about " + n + " weeks";
    }
}
