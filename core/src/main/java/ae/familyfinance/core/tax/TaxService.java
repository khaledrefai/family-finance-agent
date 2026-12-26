package ae.familyfinance.core.tax;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.plan.Amounts;
import ae.familyfinance.core.plan.IncomeKind;
import ae.familyfinance.core.plan.MoneyFacts;
import ae.familyfinance.core.plan.MoneyFacts.Snapshot;
import ae.familyfinance.core.plan.PlanService;
import ae.familyfinance.core.tax.TaxEngine.TaxedIncome;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The tax pot for pay that tax isn't taken out of. A parent switches it on per income and chooses the share; the
 * engine keeps it on each pay day, plans on the rest and counts down to the country's next due date. Parents only.
 */
@Service
public class TaxService {

    public record SourceView(String label, String url) {
    }

    public record CountryView(String code, boolean known, boolean noPersonalTax, String headline, String detail,
                              String dueNote, List<SourceView> sources, LocalDate checkedOn, String notAdvice) {
    }

    /** One income, with its share if it has one. {@code amount} is as typed (a usual month for commission). */
    public record IncomeLine(UUID id, String name, IncomeKind kind, MoneyView amount, Integer pct, LocalDate since,
                             MoneyView monthly, MoneyView keptSoFar) {
    }

    public record KeptView(String name, LocalDate on, MoneyView pay, MoneyView kept, boolean inBalance) {
    }

    public record PaymentView(UUID id, LocalDate paidOn, MoneyView amount, String note) {
    }

    /**
     * Everything the tax page shows. Amounts are null while no income has a share. {@code note} is one plain sentence
     * on where the pot stands, in the engine's own numbers.
     */
    public record TaxView(CountryView country, boolean active, boolean keptApart, LocalDate ownDueOn, LocalDate nextDue,
                          Long daysToDue, MoneyView kept, MoneyView paid, MoneyView left, MoneyView heldInAccounts,
                          MoneyView monthly, MoneyView byDue, String note, List<IncomeLine> incomes,
                          List<KeptView> recent, List<PaymentView> payments) {
    }

    public record ShareEdit(Integer pct, LocalDate since) {
    }

    public record NewPayment(String amount, LocalDate paidOn, String note) {
    }

    public record SettingsEdit(Boolean keptApart, LocalDate ownDueOn) {
    }

    private final JdbcClient db;
    private final MoneyFacts facts;
    private final PlanService plan;
    private final Clock clock;

    public TaxService(JdbcClient db, MoneyFacts facts, PlanService plan, Clock clock) {
        this.db = db;
        this.facts = facts;
        this.plan = plan;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public TaxView view(CurrentMember me) {
        requireParent(me);
        return view(me.familyId());
    }

    /** Switch a share on, change it, or switch it off ({@code pct} null or 0). The buckets are fitted to the new pay. */
    @Transactional
    public TaxView setShare(CurrentMember me, UUID incomeId, ShareEdit in) {
        requireParent(me);
        LocalDate today = LocalDate.now(clock);
        LocalDate current = db.sql("SELECT tax_aside_since FROM income WHERE id = ? AND family_id = ? AND status = 'ACTIVE'")
                .params(incomeId, me.familyId()).query((rs, n) -> java.util.Optional.ofNullable(rs.getObject(1, LocalDate.class)))
                .optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Income not found")).orElse(null);
        int pct = in == null || in.pct() == null ? 0 : in.pct();
        if (pct < 0 || pct > TaxEngine.MAX_PCT) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose a share between 1% and " + TaxEngine.MAX_PCT + "%");
        }
        if (pct == 0) {
            db.sql("UPDATE income SET tax_aside_pct = NULL, tax_aside_since = NULL WHERE id = ? AND family_id = ?")
                    .params(incomeId, me.familyId()).update();
        } else {
            LocalDate since = in.since() != null ? in.since() : current != null ? current : today;
            if (since.isAfter(today)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "The pot can start today or on an earlier day, not later");
            }
            if (since.isBefore(today.minusYears(1))) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "The pot can count pay from the last 12 months at most");
            }
            db.sql("UPDATE income SET tax_aside_pct = ?, tax_aside_since = ? WHERE id = ? AND family_id = ?")
                    .params(pct, since, incomeId, me.familyId()).update();
        }
        plan.refitBuckets(me);
        return view(me.familyId());
    }

    @Transactional
    public TaxView addPayment(CurrentMember me, NewPayment in) {
        requireParent(me);
        LocalDate today = LocalDate.now(clock);
        String cur = currency(me.familyId());
        if (in.paidOn() == null || in.paidOn().isAfter(today)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "When was it paid? It can't be in the future");
        }
        Money amount = Amounts.parse(in.amount(), cur, "tax paid");
        String note = in.note() == null || in.note().isBlank() ? null : in.note().strip();
        db.sql("INSERT INTO tax_payment (family_id, paid_on, amount_minor, note, recorded_by) VALUES (?, ?, ?, ?, ?)")
                .params(me.familyId(), in.paidOn(), amount.minor(), note, me.memberId()).update();
        return view(me.familyId());
    }

    @Transactional
    public TaxView removePayment(CurrentMember me, UUID id) {
        requireParent(me);
        int n = db.sql("DELETE FROM tax_payment WHERE id = ? AND family_id = ?").params(id, me.familyId()).update();
        if (n == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Payment not found");
        }
        return view(me.familyId());
    }

    @Transactional
    public TaxView settings(CurrentMember me, SettingsEdit in) {
        requireParent(me);
        LocalDate today = LocalDate.now(clock);
        if (in.ownDueOn() != null && in.ownDueOn().isBefore(today)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The due date has to be today or later");
        }
        if (in.ownDueOn() != null && in.ownDueOn().isAfter(today.plusYears(2))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose a due date in the next two years");
        }
        db.sql("""
                INSERT INTO tax_settings (family_id, kept_apart, own_due_on) VALUES (?, ?, ?)
                ON CONFLICT (family_id) DO UPDATE SET kept_apart = EXCLUDED.kept_apart, own_due_on = EXCLUDED.own_due_on,
                                                      updated_at = now()
                """).params(me.familyId(), Boolean.TRUE.equals(in.keptApart()), in.ownDueOn()).update();
        return view(me.familyId());
    }

    // ------------------------------------------------------------------ the view

    private TaxView view(UUID family) {
        Snapshot s = facts.load(family);
        MoneyFacts.Tax tax = s.tax();
        TaxRules.Rule r = tax.rule();
        CountryView country = new CountryView(r.country(), r.known(), r.noPersonalTax(), r.headline(), r.detail(),
                r.dueNote(), r.sources().stream().map(x -> new SourceView(x.label(), x.url())).toList(), r.checkedOn(),
                TaxRules.NOT_ADVICE);
        Map<UUID, TaxedIncome> taxed = tax.incomes().stream().collect(Collectors.toMap(t -> t.income().id(), Function.identity()));
        Map<UUID, TaxEngine.Line> lines = tax.active()
                ? tax.pot().lines().stream().collect(Collectors.toMap(TaxEngine.Line::incomeId, Function.identity()))
                : Map.of();
        List<IncomeLine> incomes = db.sql("""
                SELECT id, name, kind, amount_minor FROM income WHERE family_id = ? AND status = 'ACTIVE'
                ORDER BY amount_minor DESC, name
                """).param(family)
                .query((rs, n) -> {
                    UUID id = rs.getObject(1, UUID.class);
                    TaxedIncome t = taxed.get(id);
                    TaxEngine.Line l = lines.get(id);
                    return new IncomeLine(id, rs.getString(2), IncomeKind.valueOf(rs.getString(3)),
                            MoneyView.of(new Money(rs.getLong(4), s.currency())), t == null ? null : t.pct(),
                            t == null ? null : t.since(), l == null ? null : MoneyView.of(l.monthly()),
                            l == null ? null : MoneyView.of(l.keptSoFar()));
                }).list();
        List<PaymentView> payments = db.sql("""
                SELECT id, paid_on, amount_minor, note FROM tax_payment WHERE family_id = ? ORDER BY paid_on DESC, created_at DESC
                LIMIT 12
                """).param(family)
                .query((rs, n) -> new PaymentView(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class),
                        MoneyView.of(new Money(rs.getLong(3), s.currency())), rs.getString(4))).list();

        LocalDate own = tax.ownDueOn() != null && !tax.ownDueOn().isBefore(s.today()) ? tax.ownDueOn() : null;
        LocalDate nextDue = own != null ? own : TaxRules.nextDue(r, s.today());
        Long days = nextDue == null ? null : ChronoUnit.DAYS.between(s.today(), nextDue);
        if (!tax.active()) {
            return new TaxView(country, false, tax.keptApart(), tax.ownDueOn(), nextDue, days, null, null, null, null,
                    null, null, null, incomes, List.of(), payments);
        }
        TaxEngine.Pot p = tax.pot();
        return new TaxView(country, true, tax.keptApart(), tax.ownDueOn(), p.nextDue(), days, MoneyView.of(p.kept()),
                MoneyView.of(p.paid()), MoneyView.of(p.left()), MoneyView.of(p.heldInAccounts()), MoneyView.of(p.monthly()),
                MoneyView.of(p.byDue()), note(p, tax.keptApart()), incomes,
                p.recent().stream().map(k -> new KeptView(k.name(), k.on(), MoneyView.of(k.pay()), MoneyView.of(k.kept()),
                        k.inBalance())).toList(), payments);
    }

    static String note(TaxEngine.Pot p, boolean keptApart) {
        StringBuilder b = new StringBuilder();
        b.append("The pot holds ").append(p.left().toDisplay()).append(" and grows by about ")
                .append(p.monthly().toDisplay()).append(" a month.");
        if (p.nextDue() != null) {
            b.append(" By ").append(p.nextDue().format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.ENGLISH)))
                    .append(" it should hold about ").append(p.byDue().toDisplay()).append(".");
        }
        if (!keptApart && p.heldInAccounts().isPositive()) {
            b.append(" ").append(p.heldInAccounts().toDisplay())
                    .append(" of it is in your current accounts, so it isn't counted as free to spend.");
        }
        return b.toString();
    }

    private String currency(UUID family) {
        return db.sql("SELECT currency FROM family WHERE id = ?").param(family).query(String.class).single();
    }

    private static void requireParent(CurrentMember me) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can see the tax pot");
        }
    }
}
