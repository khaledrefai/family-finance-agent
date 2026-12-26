package ae.familyfinance.core.setup;

import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.family.AgeBand;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.plan.Amounts;
import ae.familyfinance.core.plan.CommitmentKind;
import ae.familyfinance.core.plan.Frequency;
import ae.familyfinance.core.setup.StarterBudgetEngine.Kid;
import ae.familyfinance.core.setup.StarterBudgetEngine.Level;
import ae.familyfinance.core.setup.StarterBudgetEngine.Starter;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The setup interview: a parent answers a few questions (who is in the family, ages, school and its fees, the home,
 * pay, the usual bills), and this turns the answers into a draft of everything the setup needs: the family's logins,
 * income, big regular bills and first budgets. Pure, and it saves nothing: a parent checks the draft and confirms it.
 *
 * <p>Every amount comes from here or {@link StarterBudgetEngine}. The Planner may pick a {@link Level} and write a
 * reason for each budget; when it can't be reached, {@link #ruleLevels} picks the levels from the answers.
 */
public final class InterviewEngine {

    static final int MAX_KIDS = 6;
    /**
     * When UAE school terms start: the Ministry of Education's unified calendar for public and private schools,
     * announced Feb 2026 for 2026-27 to 2028-29 (start of year, back after winter break, back after spring break).
     * Schools can differ a little, so the bill stays an estimate. After 2029 the usual dates below are used.
     */
    static final List<LocalDate> TERM_DATES = List.of(
            LocalDate.of(2026, 8, 31), LocalDate.of(2027, 1, 4), LocalDate.of(2027, 4, 12),
            LocalDate.of(2027, 8, 30), LocalDate.of(2028, 1, 3), LocalDate.of(2028, 4, 3),
            LocalDate.of(2028, 8, 28), LocalDate.of(2029, 1, 2), LocalDate.of(2029, 4, 2));
    static final List<MonthDay> TERM_STARTS = List.of(MonthDay.of(1, 3), MonthDay.of(4, 5), MonthDay.of(8, 30));
    static final int YOUNGEST_LOGIN = 6;

    // ------------------------------------------------------------------ the answers

    public record Parent(String name, String email) {
    }

    public record Child(String name, Integer age, boolean inSchool, String schoolFeeYearly, Integer terms) {
    }

    /**
     * One parent's pay. {@code parent} is 0 for the parent filling it in, 1 for the other. {@code arrived}: asked
     * when this month's pay day is today or has passed; FALSE means it is still on its way (left out: it is in).
     */
    public record Pay(Integer parent, String monthly, boolean variable, String carefulMonth, Integer payDay,
                      Boolean arrived) {

        public Pay(Integer parent, String monthly, boolean variable, String carefulMonth, Integer payDay) {
            this(parent, monthly, variable, carefulMonth, payDay, null);
        }
    }

    /** RENT (yearly rent in cheques), MORTGAGE (a monthly payment), OWNED or FAMILY (nothing to pay). */
    public record Home(String kind, String rentYearly, Integer cheques, LocalDate nextCheque, String mortgageMonthly) {
    }

    /** A bill the parent wrote in "anything else" and the Planner read out (or the parent typed). */
    public record Extra(String name, CommitmentKind kind, String amount, Frequency frequency) {
    }

    /**
     * {@code bankNow}, {@code cashNow}: what the family has today, typed by hand, so the first plan starts from real
     * money. {@code unpaid}: this month's monthly bills not paid yet (CAR_LOAN, HELPER, UTILITIES, PHONE, MORTGAGE);
     * the rest are taken as paid, so their next payment is next month.
     */
    public record Answers(List<Parent> parents, List<Child> children, Home home, List<Pay> pay, boolean car,
                          String carLoanMonthly, String helperMonthly, String utilitiesMonthly, String phoneMonthly,
                          List<Extra> extras, String notes, String bankNow, String cashNow, List<String> unpaid) {

        public Answers(List<Parent> parents, List<Child> children, Home home, List<Pay> pay, boolean car,
                       String carLoanMonthly, String helperMonthly, String utilitiesMonthly, String phoneMonthly,
                       List<Extra> extras, String notes) {
            this(parents, children, home, pay, car, carLoanMonthly, helperMonthly, utilitiesMonthly, phoneMonthly,
                    extras, notes, null, null, null);
        }

        boolean isUnpaid(String bill) {
            return unpaid != null && unpaid.contains(bill);
        }
    }

    /** What the family has today, from the interview. */
    public record MoneyNow(MoneyView bank, MoneyView cash, MoneyView total) {
    }

    // ------------------------------------------------------------------ the draft

    /** Someone in the family. {@code key} ties a login, and pocket money, to them until they exist. */
    public record Person(String key, String name, String role, Integer age, AgeBand ageBand, boolean login,
                         String note) {
    }

    public record IncomeDraft(String parentKey, String parentName, String name, String kind, MoneyView amount,
                              MoneyView planned, LocalDate nextOn, String baseOverride, String note) {
    }

    public record DateDraft(LocalDate dueOn, MoneyView amount, String label) {
    }

    public record BillDraft(String name, CommitmentKind kind, String kindLabel, MoneyView amount, Frequency frequency,
                            LocalDate nextDueOn, List<DateDraft> dates, boolean estimate, MoneyView monthly,
                            String why) {
    }

    public record PocketDraft(String key, String name, MoneyView weekly, MoneyView monthly, String reason) {
    }

    /**
     * {@code levels}: the level each budget started at, and {@code byPlanner} whether the Planner picked them.
     * {@code budgets.pocket} is empty; pocket money is in {@code pocket}, by person key.
     */
    public record Draft(List<Person> people, List<IncomeDraft> incomes, List<BillDraft> bills, MoneyView income,
                        MoneyView billsMonthly, Starter budgets, List<PocketDraft> pocket, Map<String, Level> levels,
                        Map<String, String> reasons, List<String> notes, MoneyNow moneyNow) {
    }

    private InterviewEngine() {
    }

    // ------------------------------------------------------------------ rules

    /** The levels the interview's rules pick when the Planner can't, each with a reason (no amounts in it). */
    public record Picked(Map<String, Level> levels, Map<String, String> reasons) {
    }

    public static Picked ruleLevels(Answers a, Money income, Money billsMonthly) {
        Map<String, Level> levels = new HashMap<>();
        Map<String, String> reasons = new HashMap<>();
        boolean tight = income.isPositive() && billsMonthly.percentOf(income) >= 50;
        if (a.car()) {
            reasons.put("TRANSPORT", "Fuel, Salik and parking for the family car");
        } else {
            levels.put("TRANSPORT", Level.LOW);
            reasons.put("TRANSPORT", "No car, so taxis and the metro only");
        }
        if (filled(a.helperMonthly())) {
            levels.put("GROCERIES", Level.HIGH);
            reasons.put("GROCERIES", "Food for the family and the helper who lives with you");
        } else {
            reasons.put("GROCERIES", "Food and home basics for everyone at home");
        }
        if (tight) {
            levels.put("EATING_OUT", Level.LOW);
            levels.put("ENTERTAINMENT", Level.LOW);
            reasons.put("EATING_OUT", "Kept low because the bills take half of the pay or more");
            reasons.put("ENTERTAINMENT", "Kept low because the bills take half of the pay or more");
        } else {
            reasons.put("EATING_OUT", "Meals out and deliveries");
            reasons.put("ENTERTAINMENT", kids(a) > 0 ? "Outings, cinema and activities with the kids" : "Outings and cinema");
        }
        return new Picked(levels, reasons);
    }

    // ------------------------------------------------------------------ the draft

    public static Draft draft(Answers a, String currency, LocalDate today, Map<String, Level> levels,
                              Map<String, String> reasons, boolean byPlanner) {
        if (a == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Answer the questions first");
        }
        List<String> notes = new ArrayList<>();
        List<Person> people = people(a);
        List<IncomeDraft> incomes = incomes(a, people, currency, today);
        List<BillDraft> bills = bills(a, people, currency, today, notes);

        Money income = Money.zero(currency);
        for (IncomeDraft i : incomes) {
            income = income.plus(new Money(i.planned().minor(), currency));
        }
        Money billsMonthly = Money.zero(currency);
        for (BillDraft b : bills) {
            billsMonthly = billsMonthly.plus(new Money(b.monthly().minor(), currency));
        }

        Picked rules = ruleLevels(a, income, billsMonthly);
        Map<String, Level> lv = new HashMap<>(rules.levels());
        Map<String, String> rs = new HashMap<>(rules.reasons());
        if (levels != null) {
            levels.forEach((k, v) -> {
                if (StarterBudgetEngine.isStarterCategory(k) && v != null) {
                    lv.put(k, v);
                }
            });
        }
        if (reasons != null) {
            reasons.forEach((k, v) -> {
                if (StarterBudgetEngine.isStarterCategory(k) && v != null && !v.isBlank()) {
                    rs.put(k, clip(v, 160));
                }
            });
        }
        for (String c : List.of("GROCERIES", "TRANSPORT", "EATING_OUT", "ENTERTAINMENT")) {
            lv.putIfAbsent(c, Level.USUAL);
        }

        int adults = (int) people.stream().filter(p -> p.role().equals("PARENT")).count();
        List<Kid> withLogin = new ArrayList<>();
        Map<UUID, String> keyOf = new HashMap<>();
        int younger = 0;
        for (Person p : people) {
            if (!p.role().equals("CHILD")) {
                continue;
            }
            if (p.ageBand() == null) {
                younger++;
            } else {
                UUID id = UUID.nameUUIDFromBytes(p.key().getBytes(StandardCharsets.UTF_8));
                keyOf.put(id, p.key());
                withLogin.add(new Kid(id, p.name(), p.ageBand()));
            }
        }
        Starter s = StarterBudgetEngine.starter(income, billsMonthly, adults, withLogin, younger, lv, rs);
        List<PocketDraft> pocket = s.pocket().stream()
                .map(p -> new PocketDraft(keyOf.get(p.memberId()), p.name(), p.weekly(), p.monthly(), p.reason()))
                .toList();
        Starter budgets = new Starter(s.income(), s.commitments(), s.room(), s.cap(), s.total(), s.cut(), s.note(),
                s.lines(), List.of());
        if (incomes.isEmpty()) {
            notes.add("Add at least one parent's take-home pay, so the plan has something to start from");
        }
        return new Draft(people, incomes, bills, MoneyView.of(income), MoneyView.of(billsMonthly), budgets, pocket,
                Map.copyOf(lv), Map.copyOf(rs), List.copyOf(notes), moneyNow(a, currency));
    }

    static List<Person> people(Answers a) {
        List<Parent> parents = a.parents() == null ? List.of() : a.parents();
        if (parents.isEmpty() || !filled(parents.get(0).name())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Please give your name");
        }
        if (parents.size() > 2) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A family has up to two parents in the app");
        }
        List<Person> out = new ArrayList<>();
        for (int k = 0; k < parents.size(); k++) {
            Parent p = parents.get(k);
            if (!filled(p.name())) {
                if (k == 0) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Please give your name");
                }
                continue;
            }
            out.add(new Person("parent-" + k, name(p.name()), "PARENT", null, AgeBand.ADULT, k > 0,
                    k == 0 ? "You" : "Decides the kids' asks with you"));
        }
        List<Child> children = a.children() == null ? List.of() : a.children();
        if (children.size() > MAX_KIDS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A family has up to six children in the app");
        }
        for (int k = 0; k < children.size(); k++) {
            Child c = children.get(k);
            if (!filled(c.name())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Please give each child's first name");
            }
            if (c.age() == null || c.age() < 0 || c.age() > 17) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Give " + name(c.name()) + "'s age, from 0 to 17");
            }
            boolean login = c.age() >= YOUNGEST_LOGIN;
            out.add(new Person("child-" + k, name(c.name()), "CHILD", c.age(),
                    login ? SetupService.ageBand(c.age()) : null, login,
                    login ? "Own login, with your consent" : "Under 6: counted in the budgets, no login"));
        }
        return out;
    }

    static MoneyNow moneyNow(Answers a, String cur) {
        if (a.bankNow() == null && a.cashNow() == null) {
            return null;
        }
        Money bank = typedOrZero(a.bankNow(), cur, "money in the bank today");
        Money cash = typedOrZero(a.cashNow(), cur, "cash at home");
        return new MoneyNow(MoneyView.of(bank), MoneyView.of(cash), MoneyView.of(bank.plus(cash)));
    }

    private static Money typedOrZero(String text, String cur, String what) {
        return filled(text) ? Amounts.parse(text, cur, what) : Money.zero(cur);
    }

    static List<IncomeDraft> incomes(Answers a, List<Person> people, String cur, LocalDate today) {
        List<IncomeDraft> out = new ArrayList<>();
        for (Pay p : a.pay() == null ? List.<Pay>of() : a.pay()) {
            if (!filled(p.monthly())) {
                continue;
            }
            int who = p.parent() == null ? 0 : p.parent();
            Person parent = people.stream().filter(x -> x.key().equals("parent-" + who)).findFirst()
                    .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Pay is for a parent in the family"));
            Money amount = Amounts.parse(p.monthly(), cur, parent.name() + "'s take-home pay");
            Money planned = amount;
            String base = null;
            String note = "Fixed, every month";
            if (p.variable()) {
                Money careful = Amounts.parseOptional(p.carefulMonth(), cur, parent.name() + "'s careful month");
                if (careful == null) {
                    // No careful month given: plan on three quarters of a usual month, rounded down to AED 500
                    careful = amount.scaled(75, 100).roundedDownTo(50_000);
                    note = "Commission or sales: planned on a careful month, three quarters of a usual one";
                } else {
                    note = "Commission or sales: planned on the careful month you gave";
                }
                if (careful.compareTo(amount) > 0) {
                    throw new ApiException(HttpStatus.BAD_REQUEST,
                            "A careful month can't be more than a usual month for " + parent.name());
                }
                planned = careful;
                base = careful.toMajor().toPlainString();
            }
            int day = p.payDay() == null ? 25 : p.payDay();
            LocalDate next = nextDay(today, day);
            LocalDate thisMonth = today.withDayOfMonth(Math.min(Math.max(1, day), today.lengthOfMonth()));
            if (Boolean.FALSE.equals(p.arrived()) && !thisMonth.isAfter(today)) {
                // This month's pay hasn't reached the account yet: it is on its way today, not next month
                next = today;
                note = note + ". This month's pay isn't in yet, so it is counted as on its way";
            }
            out.add(new IncomeDraft(parent.key(), parent.name(), parent.name() + "'s pay", p.variable() ? "VARIABLE" : "FIXED",
                    MoneyView.of(amount), MoneyView.of(planned), next, base, note));
        }
        return out;
    }

    static List<BillDraft> bills(Answers a, List<Person> people, String cur, LocalDate today, List<String> notes) {
        List<BillDraft> out = new ArrayList<>();
        Home h = a.home();
        if (h != null && "RENT".equals(h.kind()) && filled(h.rentYearly())) {
            Money yearly = Amounts.parse(h.rentYearly(), cur, "yearly rent");
            int cheques = h.cheques() == null ? 4 : h.cheques();
            if (!List.of(1, 2, 4, 6, 12).contains(cheques)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Rent is paid in 1, 2, 4, 6 or 12 cheques");
            }
            LocalDate first = h.nextCheque() == null || !h.nextCheque().isAfter(today) ? today.plusMonths(1) : h.nextCheque();
            Money each = yearly.dividedRoundingUp(cheques);
            String why = "AED " + whole(yearly) + " a year in " + cheques + (cheques == 1 ? " cheque" : " cheques");
            if (cheques == 2 || cheques == 6) {
                List<DateDraft> dates = new ArrayList<>();
                for (int k = 0; k < cheques; k++) {
                    dates.add(new DateDraft(first.plusMonths((long) k * (12 / cheques)), MoneyView.of(each),
                            "Cheque " + (k + 1) + " of " + cheques));
                }
                out.add(bill("Rent", CommitmentKind.RENT, each, Frequency.CUSTOM, first, dates, false, yearly, why));
            } else {
                Frequency f = cheques == 1 ? Frequency.YEARLY : cheques == 4 ? Frequency.QUARTERLY : Frequency.MONTHLY;
                out.add(bill("Rent", CommitmentKind.RENT, each, f, first, List.of(), false, yearly, why));
            }
        } else if (h != null && "MORTGAGE".equals(h.kind()) && filled(h.mortgageMonthly())) {
            Money m = Amounts.parse(h.mortgageMonthly(), cur, "monthly home loan payment");
            boolean due = a.isUnpaid("MORTGAGE");
            out.add(bill("Home loan", CommitmentKind.LOAN, m, Frequency.MONTHLY, due ? today : nextDay(today, 1), List.of(),
                    false, m.times(12), due ? "Not paid yet this month, so it is due now" : "Paid every month"));
        }

        List<Child> children = a.children() == null ? List.of() : a.children();
        for (int k = 0; k < children.size(); k++) {
            Child c = children.get(k);
            if (!c.inSchool() || !filled(c.schoolFeeYearly())) {
                continue;
            }
            String who = name(c.name());
            Money yearly = Amounts.parse(c.schoolFeeYearly(), cur, who + "'s yearly school fees");
            int terms = c.terms() == null ? 3 : c.terms();
            if (terms != 1 && terms != 3) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "School fees are paid once a year or each term");
            }
            Money each = yearly.dividedRoundingUp(terms);
            LocalDate next = terms == 3 ? nextTerm(today) : nextYearStart(today);
            out.add(bill("School fees, " + who, CommitmentKind.SCHOOL_FEES, each,
                    terms == 3 ? Frequency.TERMLY : Frequency.YEARLY, next, List.of(), true, yearly,
                    "AED " + whole(yearly) + " a year" + (terms == 3 ? ", paid each term" : ", paid once")
                            + ". The date is the official term start: check it with the school"));
        }

        monthly(out, a.carLoanMonthly(), "Car loan", CommitmentKind.LOAN, cur, today, false, "The car payment each month",
                a.isUnpaid("CAR_LOAN"));
        monthly(out, a.helperMonthly(), "Helper's salary", CommitmentKind.OTHER, cur, today, false, "Paid every month",
                a.isUnpaid("HELPER"));
        // DEWA is the Dubai bill; families counting in another currency get the plain name
        monthly(out, a.utilitiesMonthly(), "AED".equals(cur) ? "DEWA" : "Electricity and water", CommitmentKind.UTILITY, cur, today, true,
                "Water and electricity: it changes, so it is an estimate", a.isUnpaid("UTILITIES"));
        monthly(out, a.phoneMonthly(), "Phone and internet", CommitmentKind.TELECOM, cur, today, false, "Every month",
                a.isUnpaid("PHONE"));

        for (Extra e : a.extras() == null ? List.<Extra>of() : a.extras()) {
            if (!filled(e.name()) || !filled(e.amount())) {
                continue;
            }
            Frequency f = e.frequency() == null ? Frequency.MONTHLY : e.frequency();
            if (!List.of(Frequency.MONTHLY, Frequency.QUARTERLY, Frequency.TERMLY, Frequency.YEARLY).contains(f)) {
                f = Frequency.MONTHLY;
            }
            Money m = Amounts.parse(e.amount(), cur, e.name().trim());
            int perYear = switch (f) {
                case QUARTERLY -> 4;
                case TERMLY -> 3;
                case YEARLY -> 1;
                default -> 12;
            };
            out.add(bill(clip(e.name(), 80), e.kind() == null ? CommitmentKind.OTHER : e.kind(), m, f,
                    f == Frequency.MONTHLY ? nextDay(today, 1) : today.plusMonths(1), List.of(), false, m.times(perYear),
                    "From what you wrote"));
        }
        if (out.isEmpty()) {
            notes.add("No regular bills yet. You can add them later in Plan, Income and bills");
        }
        return out;
    }

    /** A monthly bill: paid this month already (next payment next month), or not yet (due now). */
    private static void monthly(List<BillDraft> out, String text, String name, CommitmentKind kind, String cur,
                                LocalDate today, boolean estimate, String why, boolean unpaid) {
        if (!filled(text)) {
            return;
        }
        Money m = Amounts.parse(text, cur, name.toLowerCase(java.util.Locale.ROOT));
        out.add(bill(name, kind, m, Frequency.MONTHLY, unpaid ? today : nextDay(today, 1), List.of(), estimate,
                m.times(12), unpaid ? "Not paid yet this month, so it is due now. " + why : why));
    }

    private static BillDraft bill(String name, CommitmentKind kind, Money amount, Frequency f, LocalDate next,
                                  List<DateDraft> dates, boolean estimate, Money yearly, String why) {
        // What the bill takes from each month: a twelfth of the year, rounded up so the reserve never falls short
        Money monthly = yearly.dividedRoundingUp(12);
        return new BillDraft(name, kind, kind.label(), MoneyView.of(amount), f, next, dates, estimate,
                MoneyView.of(monthly), why);
    }

    // ------------------------------------------------------------------ helpers

    static int kids(Answers a) {
        return a.children() == null ? 0 : a.children().size();
    }

    /** The next date (after today) on the given day of the month; short months use their last day. */
    static LocalDate nextDay(LocalDate today, int day) {
        int d = Math.max(1, Math.min(31, day));
        LocalDate m = today.withDayOfMonth(1);
        for (int k = 0; k < 3; k++) {
            LocalDate c = m.plusMonths(k);
            LocalDate on = c.withDayOfMonth(Math.min(d, c.lengthOfMonth()));
            if (on.isAfter(today)) {
                return on;
            }
        }
        return today.plusMonths(1);
    }

    static LocalDate nextTerm(LocalDate today) {
        return TERM_DATES.stream().filter(d -> d.isAfter(today)).findFirst()
                .orElseGet(() -> TERM_STARTS.stream().map(t -> nextOf(today, t)).min(LocalDate::compareTo).orElseThrow());
    }

    /** The next school year's first day, for fees paid once a year. */
    static LocalDate nextYearStart(LocalDate today) {
        return TERM_DATES.stream().filter(d -> d.getMonthValue() == 8 && d.isAfter(today)).findFirst()
                .orElseGet(() -> nextOf(today, TERM_STARTS.get(2)));
    }

    static LocalDate nextOf(LocalDate today, MonthDay md) {
        LocalDate d = md.atYear(today.getYear());
        return d.isAfter(today) ? d : md.atYear(today.getYear() + 1);
    }

    static boolean filled(String s) {
        return s != null && !s.isBlank() && !s.trim().matches("0+([.]0+)?");
    }

    private static String name(String s) {
        return clip(s, 80);
    }

    private static String clip(String s, int max) {
        String t = s.trim().replaceAll("\\s+", " ");
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String whole(Money m) {
        return String.format(java.util.Locale.ROOT, "%,d",
                m.toMajor().setScale(0, java.math.RoundingMode.HALF_UP).longValueExact());
    }
}
