package ae.familyfinance.core.setup;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.family.Role;
import ae.familyfinance.core.plan.Frequency;
import ae.familyfinance.core.plan.IncomeKind;
import ae.familyfinance.core.plan.PlanService;
import ae.familyfinance.core.plan.PlanService.NewCommitment;
import ae.familyfinance.core.plan.PlanService.NewDate;
import ae.familyfinance.core.plan.PlanService.NewIncome;
import ae.familyfinance.core.setup.InterviewEngine.Answers;
import ae.familyfinance.core.setup.InterviewEngine.BillDraft;
import ae.familyfinance.core.setup.InterviewEngine.Draft;
import ae.familyfinance.core.setup.InterviewEngine.IncomeDraft;
import ae.familyfinance.core.setup.InterviewEngine.Person;
import ae.familyfinance.core.setup.InterviewEngine.PocketDraft;
import ae.familyfinance.core.setup.SetupService.BudgetLine;
import ae.familyfinance.core.setup.SetupService.MemberAdded;
import ae.familyfinance.core.setup.SetupService.NewMember;
import ae.familyfinance.core.setup.SetupService.PocketLine;
import ae.familyfinance.core.setup.StarterBudgetEngine.Level;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The setup interview's draft and its confirm. The draft saves nothing (the Planner may ask for one, to pick the
 * budgets' levels). The confirm is a parent's tap in the app: it makes the logins, the income, the bills and the
 * budgets in one go, through the same services as the step-by-step setup, so the same checks apply.
 */
@Service
public class InterviewService {

    /** A draft with a username to suggest for each person who gets a login. */
    public record DraftView(Draft draft, Map<String, String> usernames, boolean byPlanner) {
    }

    public record Login(String key, String username, String password, String email, boolean consent) {
    }

    public record KeyPocket(String key, String weekly) {
    }

    public record Confirm(Answers answers, Map<String, Level> levels, Map<String, String> reasons,
                          List<BudgetLine> lines, List<KeyPocket> pocket, List<Login> logins) {
    }

    private final JdbcClient db;
    private final SetupService setup;
    private final PlanService plan;
    private final ae.familyfinance.core.accounts.AccountService accounts;
    private final Clock clock;

    public InterviewService(JdbcClient db, SetupService setup, PlanService plan,
                            ae.familyfinance.core.accounts.AccountService accounts, Clock clock) {
        this.db = db;
        this.setup = setup;
        this.plan = plan;
        this.accounts = accounts;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public DraftView draft(CurrentMember me, Answers answers, Map<String, Level> levels, Map<String, String> reasons,
                           boolean byPlanner) {
        requireFresh(me);
        Draft d = InterviewEngine.draft(answers, currency(me.familyId()), LocalDate.now(clock), levels, reasons, byPlanner);
        return new DraftView(d, usernames(me.familyId(), d.people()), byPlanner && levels != null && !levels.isEmpty());
    }

    @Transactional
    public SetupService.Status confirm(CurrentMember me, Confirm in) {
        requireFresh(me);
        Draft d = InterviewEngine.draft(in.answers(), currency(me.familyId()), LocalDate.now(clock), in.levels(),
                in.reasons(), false);
        if (d.incomes().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Add at least one parent's take-home pay first");
        }
        Map<String, Login> logins = new HashMap<>();
        for (Login l : in.logins() == null ? List.<Login>of() : in.logins()) {
            if (l.key() != null) {
                logins.put(l.key(), l);
            }
        }

        // 1. the people: the parent filling it in is already here; the others get their logins
        Map<String, UUID> ids = new HashMap<>();
        ids.put("parent-0", me.memberId());
        Person first = d.people().get(0);
        db.sql("UPDATE member SET display_name = ? WHERE id = ?").params(first.name(), me.memberId()).update();
        for (Person p : d.people()) {
            if (!p.login()) {
                continue;
            }
            Login l = logins.get(p.key());
            if (l == null || l.username() == null || l.username().isBlank()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Give " + p.name() + " a username");
            }
            boolean kid = p.role().equals("CHILD");
            if (kid && !l.consent()) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Tick your consent for " + p.name() + " before they can have an account");
            }
            MemberAdded m = setup.addMember(me, new NewMember(kid ? Role.CHILD : Role.PARENT, p.name(), p.age(),
                    l.username(), l.password(), kid ? null : l.email(), l.consent(), null, null));
            ids.put(p.key(), m.id());
        }

        // 2. money coming in
        for (IncomeDraft i : d.incomes()) {
            plan.createIncome(me, new NewIncome(ids.get(i.parentKey()), i.name(), IncomeKind.valueOf(i.kind()),
                    major(i.amount().minor()),
                    Frequency.MONTHLY, i.nextOn(), i.baseOverride(), null, false), false);
        }

        // 3. the big regular bills
        for (BillDraft b : d.bills()) {
            List<NewDate> dates = b.dates().stream()
                    .map(x -> new NewDate(x.dueOn(), major(x.amount().minor()), x.label())).toList();
            plan.createCommitment(me, new NewCommitment(b.name(), b.kind(), major(b.amount().minor()), b.frequency(),
                    b.frequency() == Frequency.CUSTOM ? null : b.nextDueOn(), null, b.estimate(), null, null, null,
                    null, dates.isEmpty() ? null : dates, false), false);
        }

        // 4. the money the family has today, typed by hand (never a bank link), so "free until pay day" is real
        if (d.moneyNow() != null) {
            LocalDate today = LocalDate.now(clock);
            accounts.create(me, new ae.familyfinance.core.accounts.AccountService.NewAccount("BANK", "Current account",
                    null, me.memberId(), major(d.moneyNow().bank().minor()), today, false, null, null, null));
            // Always a cash box, even empty: cash taken out of the bank later needs somewhere to go
            accounts.create(me, new ae.familyfinance.core.accounts.AccountService.NewAccount("CASH", "Cash at home",
                    null, me.memberId(), major(d.moneyNow().cash().minor()), today, false, null, null, null));
        }

        // 5. the first budgets: as the parent left them on the draft, or as drafted
        List<BudgetLine> lines = in.lines() != null && !in.lines().isEmpty() ? in.lines()
                : d.budgets().lines().stream().map(l -> new BudgetLine(l.category(), major(l.amount().minor()))).toList();
        Map<String, String> weekly = new LinkedHashMap<>();
        for (PocketDraft p : d.pocket()) {
            weekly.put(p.key(), major(p.weekly().minor()));
        }
        if (in.pocket() != null) {
            for (KeyPocket p : in.pocket()) {
                if (p.key() != null && weekly.containsKey(p.key())) {
                    weekly.put(p.key(), p.weekly());
                }
            }
        }
        List<PocketLine> pocket = weekly.entrySet().stream()
                .filter(e -> ids.containsKey(e.getKey()))
                .map(e -> new PocketLine(ids.get(e.getKey()), e.getValue())).toList();
        setup.saveBudgets(me, lines, pocket);
        return setup.status(me);
    }

    // ------------------------------------------------------------------ helpers

    /** The interview is for a family that has nothing in it yet; after that, the plan screens change things. */
    private void requireFresh(CurrentMember me) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can set up the family");
        }
        UUID f = me.familyId();
        boolean done = db.sql("SELECT is_demo OR setup_done_at IS NOT NULL FROM family WHERE id = ?").param(f)
                .query(Boolean.class).single();
        int started = db.sql("""
                SELECT (SELECT count(*) FROM income WHERE family_id = ?)
                     + (SELECT count(*) FROM commitment WHERE family_id = ?)
                     + (SELECT count(*) FROM budget WHERE family_id = ?)
                     + (SELECT count(*) FROM member WHERE family_id = ? AND id <> ?)
                """).params(f, f, f, f, me.memberId()).query(Long.class).single().intValue();
        if (done || started > 0) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Your family is already partly set up. Carry on with the steps, or change things in Plan");
        }
    }

    /** "layla.haddad" for Layla in the Haddad family, with a number added when it's taken. */
    Map<String, String> usernames(UUID family, List<Person> people) {
        String familyName = db.sql("SELECT name FROM family WHERE id = ?").param(family).query(String.class).single();
        String surname = slug(familyName.replaceAll("(?i)^the\\s+", "").replaceAll("(?i)\\s+family$", ""));
        Map<String, String> out = new LinkedHashMap<>();
        Set<String> used = new HashSet<>();
        for (Person p : people) {
            if (!p.login()) {
                continue;
            }
            String base = slug(p.name());
            if (base.isEmpty()) {
                base = p.role().equals("CHILD") ? "kid" : "parent";
            }
            if (!surname.isEmpty()) {
                base = base + "." + surname;
            }
            base = base.length() > 26 ? base.substring(0, 26) : base;
            if (base.length() < 3) {
                base = base + "123".substring(0, 3 - base.length());
            }
            String u = base;
            for (int k = 2; k < 100 && (used.contains(u) || taken(u)); k++) {
                u = base + k;
            }
            used.add(u);
            out.put(p.key(), u);
        }
        return out;
    }

    private boolean taken(String username) {
        return db.sql("SELECT count(*) FROM member WHERE username = ?").param(username).query(Long.class).single() > 0;
    }

    static String slug(String s) {
        String t = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
        return t.length() > 16 ? t.substring(0, 16) : t;
    }

    private static String major(long minor) {
        return minor / 100 + "." + String.format(Locale.ROOT, "%02d", minor % 100);
    }

    private String currency(UUID family) {
        return db.sql("SELECT currency FROM family WHERE id = ?").param(family).query(String.class).single();
    }
}
