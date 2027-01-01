package ae.familyfinance.core.family;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.family.Countries.CountryProfile;
import ae.familyfinance.core.family.Countries.CurrencyOption;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Where the family lives and which currency it counts in. A parent picks both at sign-up and can change them later.
 *
 * <p>When the currency changes and the family already has amounts saved, the parent says what those numbers are:
 * <ul>
 *   <li>{@link How#CONVERTED}: they were in the old currency. Every saved amount is multiplied once by the rate the
 *       parent typed (1 old = rate new), rounded to the nearest hundredth, and the change is kept with its rate.</li>
 *   <li>{@link How#SAME_NUMBERS}: they were typed in the new currency already (set up in the wrong one by mistake),
 *       so only the label changes. The parent has to say so; old amounts are never relabelled silently.</li>
 * </ul>
 * Plans made from the UAE-only catalogues (weekly dinners, outings), saved price comparisons and drafts an agent
 * made with the old numbers are cleared, because their figures can't be converted honestly.
 */
@Service
public class PlaceService {

    public enum How { CONVERTED, SAME_NUMBERS, NONE }

    /** What only works for UAE families paying in dirhams, in the words the app shows. */
    public static final List<String> UAE_ONLY = List.of(
            "Price search (it looks in UAE shops)",
            "Family outings and events (UAE places)",
            "Weekly dinners and the shopping list (UAE supermarket prices)",
            "The daily gold price (you can type your own price instead)",
            "Starting budgets, pocket money and school terms are suggested from UAE families: check them");

    public record Change(String fromCountry, String toCountry, String fromCurrency, String toCurrency, How how,
                         BigDecimal rate, OffsetDateTime changedAt) {
    }

    public record PlaceView(String country, String countryName, String currency, String currencyName,
                            boolean uaeFeatures, List<String> uaeOnly, boolean demo, boolean hasAmounts,
                            List<CountryProfile> countries, List<CurrencyOption> currencies, Change lastChange) {
    }

    public record NewPlace(String country, String currency, How how, String rate) {
    }

    public record PreviewLine(String what, MoneyView before, MoneyView after) {
    }

    public record Preview(How how, BigDecimal rate, List<PreviewLine> lines) {
    }

    /** One table's money columns, and how to reach the family from it. */
    private record Columns(String table, String familyWhere, List<String> positive, List<String> others) {
    }

    private static final String DIRECT = "family_id = :family";

    /** Every saved amount of a family. A column in {@code positive} has a CHECK (> 0), so it never rounds to 0. */
    private static final List<Columns> MONEY = List.of(
            new Columns("ledger_transaction", DIRECT, List.of("amount_minor"), List.of()),
            new Columns("commitment", DIRECT, List.of("amount_minor", "summer_amount_minor"),
                    List.of("reserved_minor", "balance_left_minor")),
            new Columns("commitment_occurrence", "commitment_id IN (SELECT id FROM commitment WHERE family_id = :family)",
                    List.of("amount_minor"), List.of()),
            new Columns("income", DIRECT, List.of("amount_minor"), List.of("base_override_minor")),
            new Columns("income_receipt", "income_id IN (SELECT id FROM income WHERE family_id = :family)",
                    List.of(), List.of("amount_minor")),
            new Columns("budget", DIRECT, List.of(), List.of("limit_minor")),
            new Columns("family_rule", DIRECT, List.of(), List.of("limit_minor")),
            new Columns("spending_request", DIRECT, List.of(), List.of("amount_minor")),
            new Columns("goal", DIRECT, List.of("target_minor"), List.of("saved_minor", "monthly_minor")),
            new Columns("challenge", DIRECT, List.of(), List.of("weekly_target_minor")),
            new Columns("money_account", DIRECT, List.of("limit_minor"), List.of("balance_minor")),
            new Columns("source_document", DIRECT, List.of("total_minor"), List.of("closing_minor")),
            new Columns("document_line", "document_id IN (SELECT id FROM source_document WHERE family_id = :family)",
                    List.of("amount_minor"), List.of()),
            new Columns("gold_holding", DIRECT, List.of("paid_minor"), List.of()),
            new Columns("gold_price", DIRECT, List.of("per_gram_minor"), List.of()),
            new Columns("silver_price", DIRECT, List.of("per_ounce_minor"), List.of()),
            new Columns("silver_jar", DIRECT, List.of(), List.of("saved_minor")),
            new Columns("silver_coin", DIRECT, List.of("paid_minor"), List.of("from_jar_minor")),
            new Columns("fresh_start", DIRECT, List.of(),
                    List.of("money_now_minor", "unplaced_minor", "must_pay_minor", "left_minor")),
            new Columns("fresh_start_line", "fresh_start_id IN (SELECT id FROM fresh_start WHERE family_id = :family)",
                    List.of(), List.of("amount_minor")),
            new Columns("tax_payment", DIRECT, List.of("amount_minor"), List.of()),
            new Columns("home_need", DIRECT, List.of("estimate_minor", "best_minor"), List.of()),
            new Columns("demo_order", DIRECT, List.of("total_minor"), List.of()));

    /** Tables with their own currency column for the family's rows. */
    private static final List<String> CURRENCY_TABLES = List.of("ledger_transaction", "commitment", "income", "budget",
            "spending_request", "goal", "money_account", "gold_holding", "gold_price", "silver_price", "silver_jar", "silver_coin", "fresh_start", "demo_order");

    private static final String SIGNED_WALLET = "wallet_id IN (SELECT id FROM demo_wallet WHERE family_id = :family)";

    private static final BigDecimal MAX_RATE = new BigDecimal("1000000");

    private final JdbcClient db;

    public PlaceService(JdbcClient db) {
        this.db = db;
    }

    @Transactional(readOnly = true)
    public PlaceView view(CurrentMember me) {
        requireParent(me);
        return view(me.familyId());
    }

    /** What some of the family's amounts would become, so the parent can check the rate before saving. */
    @Transactional(readOnly = true)
    public Preview preview(CurrentMember me, NewPlace in) {
        requireParent(me);
        Plan p = plan(me.familyId(), in);
        List<PreviewLine> lines = new ArrayList<>();
        if (p.how() != How.NONE) {
            example(lines, me.familyId(), p, "Take-home pay",
                    "SELECT amount_minor FROM income WHERE family_id = ? AND status = 'ACTIVE' ORDER BY amount_minor DESC LIMIT 1");
            example(lines, me.familyId(), p, "Biggest bill",
                    "SELECT amount_minor FROM commitment WHERE family_id = ? AND status = 'ACTIVE' ORDER BY amount_minor DESC LIMIT 1");
            example(lines, me.familyId(), p, "Biggest budget",
                    "SELECT limit_minor FROM budget WHERE family_id = ? ORDER BY limit_minor DESC LIMIT 1");
            example(lines, me.familyId(), p, "Biggest goal",
                    "SELECT target_minor FROM goal WHERE family_id = ? AND status = 'ACTIVE' ORDER BY target_minor DESC LIMIT 1");
        }
        return new Preview(p.how(), p.rate(), lines);
    }

    @Transactional
    public PlaceView change(CurrentMember me, NewPlace in) {
        requireParent(me);
        UUID family = me.familyId();
        Plan p = plan(family, in);
        if (p.how() == How.CONVERTED) {
            convert(family, p.rate());
        }
        if (p.how() != How.NONE) {
            for (String t : CURRENCY_TABLES) {
                db.sql("UPDATE " + t + " SET currency = :cur WHERE family_id = :family")
                        .param("cur", p.currency()).param("family", family).update();
            }
            db.sql("UPDATE demo_wallet SET currency = :cur WHERE family_id = :family")
                    .param("cur", p.currency()).param("family", family).update();
            // Plans and drafts whose figures came from the old currency's catalogues or an agent's words
            db.sql("DELETE FROM meal_plan WHERE family_id = ?").param(family).update();
            db.sql("DELETE FROM outing_plan WHERE family_id = ?").param(family).update();
            db.sql("DELETE FROM price_comparison WHERE family_id = ?").param(family).update();
            db.sql("UPDATE agent_proposal SET status = 'DISMISSED' WHERE family_id = ? AND status = 'PROPOSED'")
                    .param(family).update();
        }
        if (p.how() != How.NONE || !p.country().equals(p.from().country())) {
            db.sql("UPDATE family SET country = ?, currency = ? WHERE id = ?")
                    .params(p.country(), p.currency(), family).update();
            db.sql("""
                    INSERT INTO family_place_change (family_id, member_id, from_country, to_country, from_currency,
                                                     to_currency, how, rate)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """).params(family, me.memberId(), p.from().country(), p.country(), p.from().currency(),
                    p.currency(), p.how().name(), p.rate()).update();
        }
        return view(family);
    }

    /** "The rate 0.22 means 1 AED = 0.22 GBP." In hundredths, rounded half up, exactly as the database does it. */
    public static long convertMinor(long minor, BigDecimal rate) {
        return new BigDecimal(minor).multiply(rate).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    public static BigDecimal parseRate(String text) {
        if (text == null || text.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Type the exchange rate: what 1 of the old currency is in the new one");
        }
        BigDecimal rate;
        try {
            rate = new BigDecimal(text.trim().replace(",", "."));
        } catch (NumberFormatException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "I couldn't read the rate \"" + text + "\". Type a number like 0.22");
        }
        if (rate.signum() <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The rate must be more than zero");
        }
        if (rate.compareTo(MAX_RATE) > 0 || rate.stripTrailingZeros().scale() > 8) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "That rate looks wrong. Type it like 0.22 or 3.75");
        }
        return rate.stripTrailingZeros();
    }

    // ------------------------------------------------------------------ inside

    private record Current(String country, String currency, boolean demo) {
    }

    private record Plan(Current from, String country, String currency, How how, BigDecimal rate) {
    }

    private Plan plan(UUID family, NewPlace in) {
        Current from = current(family);
        if (from.demo()) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "The demo family stays in the UAE. Start your own family to try another country or currency");
        }
        CountryProfile country = Countries.find(in.country()).orElseThrow(() ->
                new ApiException(HttpStatus.BAD_REQUEST, "Pick a country from the list"));
        String currency = in.currency() == null || in.currency().isBlank() ? country.currency()
                : Countries.currency(in.currency()).map(CurrencyOption::code).orElseThrow(() ->
                        new ApiException(HttpStatus.BAD_REQUEST, "Pick a currency from the list"));
        if (currency.equals(from.currency())) {
            return new Plan(from, country.code(), currency, How.NONE, null);
        }
        if (!hasAmounts(family)) {
            return new Plan(from, country.code(), currency, How.SAME_NUMBERS, null);
        }
        if (in.how() == How.CONVERTED) {
            return new Plan(from, country.code(), currency, How.CONVERTED, parseRate(in.rate()));
        }
        if (in.how() == How.SAME_NUMBERS) {
            return new Plan(from, country.code(), currency, How.SAME_NUMBERS, null);
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "Say whether your saved amounts are in " + from.currency()
                + " (convert them) or already in " + currency + " (keep the numbers)");
    }

    private void convert(UUID family, BigDecimal rate) {
        for (Columns c : MONEY) {
            List<String> sets = new ArrayList<>();
            // GREATEST skips NULLs, so an empty column (a non-card's limit) must stay empty on its own
            c.positive().forEach(col -> sets.add(col + " = CASE WHEN " + col + " IS NULL THEN NULL ELSE GREATEST(1, ROUND("
                    + col + " * :rate)) END"));
            c.others().forEach(col -> sets.add(col + " = ROUND(" + col + " * :rate)"));
            db.sql("UPDATE " + c.table() + " SET " + String.join(", ", sets) + " WHERE " + c.familyWhere())
                    .param("rate", rate).param("family", family).update();
        }
        // Signed wallet entries (+ in, - out) can't become zero either
        db.sql("UPDATE demo_wallet_entry SET amount_minor = CASE WHEN amount_minor > 0"
                        + " THEN GREATEST(1, ROUND(amount_minor * :rate)) ELSE LEAST(-1, ROUND(amount_minor * :rate)) END"
                        + " WHERE " + SIGNED_WALLET)
                .param("rate", rate).param("family", family).update();
    }

    private void example(List<PreviewLine> lines, UUID family, Plan p, String what, String sql) {
        db.sql(sql).param(family).query(Long.class).optional().ifPresent(minor -> lines.add(new PreviewLine(what,
                MoneyView.of(new Money(minor, p.from().currency())),
                MoneyView.of(new Money(p.how() == How.CONVERTED ? convertMinor(minor, p.rate()) : minor, p.currency())))));
    }

    private PlaceView view(UUID family) {
        Current c = current(family);
        Change last = db.sql("""
                SELECT from_country, to_country, from_currency, to_currency, how, rate, changed_at
                FROM family_place_change WHERE family_id = ? ORDER BY changed_at DESC LIMIT 1
                """).param(family).query((rs, n) -> new Change(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getString(4), How.valueOf(rs.getString(5)),
                rs.getBigDecimal(6) == null ? null : rs.getBigDecimal(6).stripTrailingZeros(),
                rs.getObject(7, OffsetDateTime.class))).optional().orElse(null);
        boolean uae = Countries.uaeFeatures(c.country(), c.currency());
        return new PlaceView(c.country(), Countries.name(c.country()), c.currency(),
                Countries.currency(c.currency()).map(CurrencyOption::name).orElse(c.currency()), uae,
                uae ? List.of() : UAE_ONLY, c.demo(), hasAmounts(family), Countries.ALL, Countries.CURRENCIES, last);
    }

    private Current current(UUID family) {
        return db.sql("SELECT country, currency, is_demo FROM family WHERE id = ?").param(family)
                .query((rs, n) -> new Current(rs.getString(1).trim(), rs.getString(2).trim(), rs.getBoolean(3))).single();
    }

    private boolean hasAmounts(UUID family) {
        return Boolean.TRUE.equals(db.sql("""
                SELECT EXISTS (SELECT 1 FROM income WHERE family_id = :f)
                    OR EXISTS (SELECT 1 FROM commitment WHERE family_id = :f)
                    OR EXISTS (SELECT 1 FROM budget WHERE family_id = :f)
                    OR EXISTS (SELECT 1 FROM goal WHERE family_id = :f)
                    OR EXISTS (SELECT 1 FROM money_account WHERE family_id = :f)
                    OR EXISTS (SELECT 1 FROM ledger_transaction WHERE family_id = :f)
                    OR EXISTS (SELECT 1 FROM spending_request WHERE family_id = :f)
                    OR EXISTS (SELECT 1 FROM gold_holding WHERE family_id = :f)
                """).param("f", family).query(Boolean.class).single());
    }

    private static void requireParent(CurrentMember me) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can change the country or currency");
        }
    }
}
