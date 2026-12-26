package ae.familyfinance.core.tax;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.plan.CashflowEngine;
import ae.familyfinance.core.plan.CashflowEngine.Arrived;
import ae.familyfinance.core.plan.CashflowEngine.Dated;
import ae.familyfinance.core.plan.CashflowEngine.IncomeFact;
import ae.familyfinance.core.plan.Frequency;
import ae.familyfinance.core.plan.IncomeKind;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The tax pot's maths. Plain Java with no database, so every rule is easy to test.
 *
 * <ol>
 *   <li>A parent picks a share (1 to 60 percent) for an income that tax isn't taken out of. The app never suggests one.</li>
 *   <li>On each pay day from the day it was switched on, that share of the pay goes into the pot. Fixed pay counts
 *       on its pay days; commission or sales on the amounts recorded as paid; one-off money on the day it came.</li>
 *   <li>The plan only uses the rest: {@link #afterTax} is what each pay is planned as.</li>
 *   <li>Tax a parent says was paid comes out of the pot. What is left is never below zero.</li>
 *   <li>The part of the pot that is already in the typed balances ({@link Pot#heldInAccounts}) isn't free to spend.
 *       Pay that hasn't reached the balance yet isn't in it, so its share isn't taken off the balance twice.</li>
 * </ol>
 */
public final class TaxEngine {

    public static final int MAX_PCT = 60;

    /** An income with a tax share, as typed (the full pay, before the share is kept). */
    public record TaxedIncome(IncomeFact income, int pct, LocalDate since) {
    }

    /** One pay day's share. {@code inBalance} false: the pay hasn't reached the typed balance yet. */
    public record Kept(UUID incomeId, String name, LocalDate on, Money pay, Money kept, boolean inBalance) {
    }

    public record Line(UUID incomeId, String name, IncomeKind kind, int pct, LocalDate since, Money monthly, Money keptSoFar) {
    }

    /**
     * @param kept           everything kept since the pot was switched on
     * @param paid           tax recorded as paid since then
     * @param left           kept − paid, at least zero
     * @param heldInAccounts the part of {@code left} already in the typed balances
     * @param monthly        what a usual month adds
     * @param nextDue        the next due date (null: none known)
     * @param byDue          what the pot will hold on {@code nextDue}, with the pay still to come before it
     */
    public record Pot(Money kept, Money paid, Money left, Money heldInAccounts, Money monthly, LocalDate nextDue,
                      Money byDue, List<Line> lines, List<Kept> recent) {
    }

    private TaxEngine() {
    }

    /** What a pay is planned as once the share is kept: the pay less its share, so the two always add up. */
    public static Money afterTax(Money pay, int pct) {
        return pay.minus(share(pay, pct));
    }

    /** The share of one pay kept for tax, rounded half up to the fils. */
    public static Money share(Money pay, int pct) {
        return pay.scaled(pct, 100);
    }

    /**
     * @param pending pay days that have come but aren't in the typed balance yet ("free until pay day" still adds them)
     */
    public static Pot pot(List<TaxedIncome> incomes, List<Dated> payments, Set<Arrived> pending, LocalDate today,
                          String currency, LocalDate nextDue) {
        Money zero = Money.zero(currency);
        Money kept = zero;
        Money inBalance = zero;
        Money monthly = zero;
        Money ahead = zero;
        LocalDate earliest = null;
        List<Line> lines = new ArrayList<>();
        List<Kept> all = new ArrayList<>();
        for (TaxedIncome t : incomes) {
            IncomeFact i = t.income();
            if (earliest == null || t.since().isBefore(earliest)) {
                earliest = t.since();
            }
            Money own = zero;
            for (Dated d : paid(i, t.since(), today)) {
                Money pay = new Money(d.minor(), currency);
                Money share = share(pay, t.pct());
                boolean in = !pending.contains(new Arrived(i.id(), d.on()));
                all.add(new Kept(i.id(), i.name(), d.on(), pay, share, in));
                own = own.plus(share);
                if (in) {
                    inBalance = inBalance.plus(share);
                }
            }
            kept = kept.plus(own);
            Money month = share(plannedMonthly(i, today, currency), t.pct());
            monthly = monthly.plus(month);
            lines.add(new Line(i.id(), i.name(), i.kind(), t.pct(), t.since(), month, own));
            if (nextDue != null) {
                for (LocalDate d : payDays(i, today.plusDays(1), nextDue)) {
                    Money pay = i.kind() == IncomeKind.VARIABLE ? plannedMonthly(i, today, currency) : new Money(i.amountMinor(), currency);
                    ahead = ahead.plus(share(pay, t.pct()));
                }
            }
        }
        Money paid = zero;
        for (Dated p : payments) {
            if (earliest != null && !p.on().isBefore(earliest) && !p.on().isAfter(today)) {
                paid = paid.plus(new Money(p.minor(), currency));
            }
        }
        Money left = kept.minus(paid).max(zero);
        Money held = inBalance.minus(paid).max(zero);
        all.sort(Comparator.comparing(Kept::on).reversed().thenComparing(Kept::name));
        return new Pot(kept, paid, left, held, monthly, nextDue, left.plus(ahead), List.copyOf(lines),
                List.copyOf(all.subList(0, Math.min(6, all.size()))));
    }

    /** Pay that came in {@code [from, to]}: fixed pay days, recorded commission or sales, a one-off on its day. */
    static List<Dated> paid(IncomeFact i, LocalDate from, LocalDate to) {
        List<Dated> out = new ArrayList<>();
        switch (i.kind()) {
            case VARIABLE -> i.receipts().stream()
                    .filter(r -> !r.on().isBefore(from) && !r.on().isAfter(to) && r.minor() > 0)
                    .forEach(out::add);
            case ONE_OFF -> {
                if (!i.nextOn().isBefore(from) && !i.nextOn().isAfter(to)) {
                    out.add(new Dated(i.nextOn(), i.amountMinor(), null));
                }
            }
            case FIXED -> payDays(i, from, to).forEach(d -> out.add(new Dated(d, i.amountMinor(), null)));
        }
        return out;
    }

    /**
     * Pay days in {@code [from, to]}, counted both ways from the income's pay day so past ones are found too.
     * Each is worked out from that day (31 Jan, 28 Feb, 31 Mar), not from the one before. Commission is monthly.
     */
    static List<LocalDate> payDays(IncomeFact i, LocalDate from, LocalDate to) {
        List<LocalDate> out = new ArrayList<>();
        if (i.kind() == IncomeKind.ONE_OFF || to.isBefore(from)) {
            return out;
        }
        Frequency f = i.kind() == IncomeKind.VARIABLE ? Frequency.MONTHLY : i.frequency();
        for (int k = -1200; k <= 1200; k++) {
            LocalDate d = switch (f) {
                case WEEKLY -> i.nextOn().plusWeeks(k);
                case YEARLY -> i.nextOn().plusYears(k);
                default -> i.nextOn().plusMonths(k);
            };
            if (d.isAfter(to)) {
                break;
            }
            if (!d.isBefore(from)) {
                out.add(d);
            }
        }
        return out;
    }

    /** A usual month's pay, the way the plan counts it (before the share is kept). */
    static Money plannedMonthly(IncomeFact i, LocalDate today, String currency) {
        return switch (i.kind()) {
            case ONE_OFF -> Money.zero(currency);
            case VARIABLE -> i.baseOverrideMinor() != null ? new Money(i.baseOverrideMinor(), currency)
                    : CashflowEngine.cautiousBase(i.receipts(), today, currency);
            case FIXED -> switch (i.frequency()) {
                case WEEKLY -> new Money(i.amountMinor(), currency).scaled(52, 12);
                case YEARLY -> new Money(i.amountMinor(), currency).scaled(1, 12);
                default -> new Money(i.amountMinor(), currency);
            };
        };
    }
}
