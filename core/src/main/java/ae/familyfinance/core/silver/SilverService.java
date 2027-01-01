package ae.familyfinance.core.silver;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.live.LiveKind;
import ae.familyfinance.core.live.Outbox;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.plan.Amounts;
import ae.familyfinance.core.wallet.WalletService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Kids save for a silver coin. The kid moves demo money from their wallet into a silver jar (and can take it back).
 * When the jar holds one ounce at today's price, a parent buys the coin outside the app and records it here; the coin
 * is the kid's and shows at today's price. A child never records a coin, and an agent never does either.
 *
 * <p>Saving, not investing: the words always say the price goes up and down, and never when to buy.
 */
@Service
public class SilverService {

    public static final String PRICE_NOTE = "Silver prices go up and down every day, so a coin can be worth more or "
            + "less than you paid. Shops add a little to the price for making the coin.";

    public record Price(MoneyView perOunce, OffsetDateTime asOf, String source, boolean sample) {
    }

    public record JarView(MoneyView saved, MoneyView target, MoneyView left, int percent, boolean ready, Integer weeksLeft) {
    }

    public record CoinView(UUID id, int ounces, MoneyView paid, MoneyView fromJar, LocalDate boughtOn, MoneyView valueToday) {
    }

    /** A kid's silver: today's price (null when no price in the family's currency), the open jar, the coins. */
    public record SilverView(UUID memberId, String name, Price price, JarView jar, List<CoinView> coins, int ounces,
                             MoneyView coinsValue, MoneyView wallet, MoneyView pocketWeekly, Integer weeksForOne,
                             String ounceGrams, String note) {
    }

    private final JdbcClient db;
    private final Clock clock;
    private final Outbox outbox;
    private final WalletService wallets;

    public SilverService(JdbcClient db, Clock clock, Outbox outbox, WalletService wallets) {
        this.db = db;
        this.clock = clock;
        this.outbox = outbox;
        this.wallets = wallets;
    }

    // ------------------------------------------------------------------ reading

    @Transactional(readOnly = true)
    public SilverView view(CurrentMember me, UUID memberId) {
        UUID who = memberId == null ? me.memberId() : memberId;
        if (!me.isParent() && !who.equals(me.memberId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "You can only see your own silver");
        }
        return view(me.familyId(), child(me.familyId(), who));
    }

    /** Every child's silver, for a parent's Family tab. */
    @Transactional(readOnly = true)
    public List<SilverView> family(CurrentMember me) {
        requireParent(me, "Only a parent sees every child's silver");
        return db.sql("SELECT id, display_name FROM member WHERE family_id = ? AND role = 'CHILD' AND active ORDER BY created_at, display_name")
                .param(me.familyId()).query((rs, n) -> new Kid(rs.getObject(1, UUID.class), rs.getString(2))).list()
                .stream().map(k -> view(me.familyId(), k)).toList();
    }

    // ------------------------------------------------------------------ the kid's jar

    /** The kid puts some of their wallet into the silver jar (opened on the first save). */
    @Transactional
    public SilverView save(CurrentMember me, String amountText) {
        if (me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "A child puts their own money in their silver jar");
        }
        String cur = currency(me.familyId());
        Money amount = Amounts.parse(amountText, cur, "amount");
        UUID wallet = wallet(me.familyId(), me.memberId());
        db.sql("SELECT id FROM demo_wallet WHERE id = ? FOR UPDATE").param(wallet).query(UUID.class).single();
        long balance = balance(wallet);
        if (amount.minor() > balance) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "You have " + new Money(Math.max(0, balance), cur).toDisplay()
                    + " in your wallet, so you can put in up to that");
        }
        UUID jar = openJar(me.familyId(), me.memberId()).orElseGet(() -> {
            UUID id = UUID.randomUUID();
            db.sql("INSERT INTO silver_jar (id, family_id, member_id, currency) VALUES (?, ?, ?, ?)")
                    .params(id, me.familyId(), me.memberId(), cur).update();
            return id;
        });
        db.sql("UPDATE silver_jar SET saved_minor = saved_minor + ? WHERE id = ?").params(amount.minor(), jar).update();
        db.sql("INSERT INTO demo_wallet_entry (wallet_id, kind, amount_minor, description) VALUES (?, 'SAVINGS_MOVE', ?, ?)")
                .params(wallet, -amount.minor(), "Into my silver jar (demo money)").update();
        walletChanged(me.familyId(), me.memberId(), wallet, cur);
        return view(me.familyId(), child(me.familyId(), me.memberId()));
    }

    /** The kid takes money back out of the jar into their wallet. Allowed: it is their money. */
    @Transactional
    public SilverView takeBack(CurrentMember me, String amountText) {
        if (me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only the child takes money out of their silver jar");
        }
        String cur = currency(me.familyId());
        Money amount = Amounts.parse(amountText, cur, "amount");
        UUID jar = openJar(me.familyId(), me.memberId())
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Your silver jar is empty"));
        long saved = db.sql("SELECT saved_minor FROM silver_jar WHERE id = ? FOR UPDATE").param(jar).query(Long.class).single();
        if (amount.minor() > saved) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Your silver jar has " + new Money(saved, cur).toDisplay());
        }
        UUID wallet = wallet(me.familyId(), me.memberId());
        db.sql("UPDATE silver_jar SET saved_minor = saved_minor - ? WHERE id = ?").params(amount.minor(), jar).update();
        db.sql("INSERT INTO demo_wallet_entry (wallet_id, kind, amount_minor, description) VALUES (?, 'SAVINGS_MOVE', ?, ?)")
                .params(wallet, amount.minor(), "Out of my silver jar (demo money)").update();
        walletChanged(me.familyId(), me.memberId(), wallet, cur);
        return view(me.familyId(), child(me.familyId(), me.memberId()));
    }

    // ------------------------------------------------------------------ parents

    /**
     * A parent bought the coin for the kid. The jar pays up to what was paid; anything left in the jar goes back to the
     * kid's wallet, and a parent covers any gap. +5 stars, once per coin.
     */
    @Transactional
    public SilverView bought(CurrentMember me, UUID kidId, String paidText, LocalDate boughtOn) {
        requireParent(me, "Only a parent buys the silver coin");
        Kid kid = child(me.familyId(), kidId);
        String cur = currency(me.familyId());
        Money paid = Amounts.parse(paidText, cur, "price paid");
        LocalDate today = LocalDate.now(clock);
        LocalDate on = boughtOn == null ? today : boughtOn;
        if (on.isAfter(today)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "That date is in the future");
        }
        UUID jar = openJar(me.familyId(), kid.id())
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, kid.name() + " has no silver jar yet"));
        long saved = db.sql("SELECT saved_minor FROM silver_jar WHERE id = ? FOR UPDATE").param(jar).query(Long.class).single();
        if (saved <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, kid.name() + "'s silver jar is empty");
        }
        long fromJar = Math.min(saved, paid.minor());
        long leftOver = saved - fromJar;
        db.sql("UPDATE silver_jar SET status = 'BOUGHT', bought_at = now() WHERE id = ?").param(jar).update();
        db.sql("""
                INSERT INTO silver_coin (family_id, member_id, jar_id, ounces, paid_minor, from_jar_minor, currency, bought_on, bought_by)
                VALUES (?, ?, ?, 1, ?, ?, ?, ?, ?)
                """).params(me.familyId(), kid.id(), jar, paid.minor(), fromJar, cur, on, me.memberId()).update();
        UUID wallet = wallet(me.familyId(), kid.id());
        if (leftOver > 0) {
            db.sql("INSERT INTO demo_wallet_entry (wallet_id, kind, amount_minor, description) VALUES (?, 'SAVINGS_MOVE', ?, ?)")
                    .params(wallet, leftOver, "Left in my silver jar after the coin (demo money)").update();
        }
        db.sql("INSERT INTO points_entry (family_id, member_id, points, reason) VALUES (?, ?, 5, ?)")
                .params(me.familyId(), kid.id(), "Saved for a silver coin").update();
        walletChanged(me.familyId(), kid.id(), wallet, cur);
        return view(me.familyId(), kid);
    }

    /** Today's price of a 1-ounce coin, as a parent read it at the shop. Used for this family only. */
    @Transactional
    public Price setPrice(CurrentMember me, String perOunceText) {
        requireParent(me, "Only a parent sets the silver price");
        String cur = currency(me.familyId());
        Money perOunce = Amounts.parse(perOunceText, cur, "price for one ounce");
        String name = db.sql("SELECT display_name FROM member WHERE id = ?").param(me.memberId()).query(String.class).single();
        db.sql("INSERT INTO silver_price (family_id, per_ounce_minor, currency, as_of, source) VALUES (?, ?, ?, ?, ?)")
                .params(me.familyId(), perOunce.minor(), cur, OffsetDateTime.now(clock), cut("Typed in by " + name, 120))
                .update();
        return price(me.familyId(), cur).orElseThrow();
    }

    // ------------------------------------------------------------------ helpers

    private record Kid(UUID id, String name) {
    }

    private SilverView view(UUID family, Kid kid) {
        String cur = currency(family);
        Optional<Price> price = price(family, cur);
        long weekly = wallets.weeklyPocketMinor(family, kid.id());
        UUID wallet = wallet(family, kid.id());
        Money walletNow = new Money(balance(wallet), cur);

        JarView jar = null;
        Optional<UUID> open = openJar(family, kid.id());
        if (open.isPresent()) {
            Money saved = new Money(db.sql("SELECT saved_minor FROM silver_jar WHERE id = ?").param(open.get())
                    .query(Long.class).single(), cur);
            if (price.isPresent()) {
                SilverEngine.Jar j = SilverEngine.jar(saved, money(price.get().perOunce()), weekly);
                jar = new JarView(MoneyView.of(j.saved()), MoneyView.of(j.target()), MoneyView.of(j.left()), j.percent(),
                        j.ready(), j.weeksLeft());
            } else {
                jar = new JarView(MoneyView.of(saved), null, null, 0, false, null);
            }
        }
        Money perOunce = price.map(p -> money(p.perOunce())).orElse(null);
        List<CoinView> coins = db.sql("""
                SELECT id, ounces, paid_minor, from_jar_minor, bought_on FROM silver_coin
                WHERE family_id = ? AND member_id = ? ORDER BY bought_on, created_at
                """).params(family, kid.id())
                .query((rs, n) -> new CoinView(rs.getObject(1, UUID.class), rs.getInt(2),
                        MoneyView.of(new Money(rs.getLong(3), cur)), MoneyView.of(new Money(rs.getLong(4), cur)),
                        rs.getObject(5, LocalDate.class),
                        perOunce == null ? null : MoneyView.of(SilverEngine.value(rs.getInt(2), perOunce))))
                .list();
        int ounces = coins.stream().mapToInt(CoinView::ounces).sum();
        MoneyView coinsValue = perOunce == null ? null : MoneyView.of(SilverEngine.value(Math.max(ounces, 0), perOunce));
        Integer weeksForOne = perOunce != null && weekly > 0 ? (int) SilverEngine.weeks(perOunce.minor(), weekly) : null;
        return new SilverView(kid.id(), kid.name(), price.orElse(null), jar, coins, ounces, coinsValue,
                MoneyView.of(walletNow), weekly > 0 ? MoneyView.of(new Money(weekly, cur)) : null, weeksForOne,
                SilverEngine.OUNCE_GRAMS, PRICE_NOTE);
    }

    Optional<Price> price(UUID family, String cur) {
        return db.sql("""
                SELECT per_ounce_minor, as_of, source, seeded FROM silver_price
                WHERE (family_id = ? OR family_id IS NULL) AND currency = ?
                ORDER BY seeded, family_id NULLS LAST, as_of DESC LIMIT 1
                """).params(family, cur)
                .query((rs, n) -> new Price(MoneyView.of(new Money(rs.getLong(1), cur)),
                        rs.getObject(2, OffsetDateTime.class), rs.getString(3), rs.getBoolean(4)))
                .optional();
    }

    private Kid child(UUID family, UUID id) {
        return db.sql("SELECT id, display_name FROM member WHERE id = ? AND family_id = ? AND role = 'CHILD'")
                .params(id, family).query((rs, n) -> new Kid(rs.getObject(1, UUID.class), rs.getString(2))).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Child not found"));
    }

    private Optional<UUID> openJar(UUID family, UUID kid) {
        return db.sql("SELECT id FROM silver_jar WHERE family_id = ? AND member_id = ? AND status = 'OPEN'")
                .params(family, kid).query(UUID.class).optional();
    }

    private UUID wallet(UUID family, UUID kid) {
        return db.sql("SELECT id FROM demo_wallet WHERE family_id = ? AND member_id = ?").params(family, kid)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "No wallet for this child"));
    }

    private long balance(UUID wallet) {
        return db.sql("SELECT COALESCE(SUM(amount_minor), 0) FROM demo_wallet_entry WHERE wallet_id = ?")
                .param(wallet).query(Long.class).single();
    }

    private void walletChanged(UUID family, UUID kid, UUID wallet, String cur) {
        outbox.publish(family, LiveKind.WALLET_CHANGED, kid, null,
                Map.of("balance", MoneyView.of(new Money(balance(wallet), cur)).text()));
    }

    private String currency(UUID family) {
        return db.sql("SELECT currency FROM family WHERE id = ?").param(family).query(String.class).single();
    }

    private static Money money(MoneyView v) {
        return new Money(v.minor(), v.currency());
    }

    private static void requireParent(CurrentMember me, String message) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, message);
        }
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
