package ae.familyfinance.core.silver;

import ae.familyfinance.core.money.Money;

/**
 * The sums behind a kid's silver jar. Pure: no database, no clock. Prices are whole fils per troy ounce, so a coin's
 * value is one multiplication and a jar's progress is one division, both done here and never by an agent.
 */
public final class SilverEngine {

    /** One troy ounce is 31.1035 grams: shown to kids as "about 31 grams". */
    public static final String OUNCE_GRAMS = "31.1";

    public record Jar(Money saved, Money target, Money left, int percent, boolean ready, Integer weeksLeft) {
    }

    private SilverEngine() {
    }

    /** How far the jar is towards one ounce at today's price, and weeks of pocket money still to go (null if none). */
    public static Jar jar(Money saved, Money perOunce, long weeklyPocketMinor) {
        Money left = perOunce.minus(saved).max(Money.zero(perOunce.currency()));
        int percent = saved.isPositive() ? Math.min(100, saved.percentOf(perOunce)) : 0;
        boolean ready = !left.isPositive();
        Integer weeks = weeklyPocketMinor > 0 ? (int) weeks(left.minor(), weeklyPocketMinor) : null;
        return new Jar(saved, perOunce, left, ready ? 100 : Math.min(percent, 99), ready, weeks);
    }

    /** Coins at today's price per ounce. */
    public static Money value(int ounces, Money perOunce) {
        return perOunce.times(ounces);
    }

    /** Whole weeks of pocket money to cover an amount, rounded up. */
    public static long weeks(long amountMinor, long weeklyMinor) {
        return amountMinor <= 0 ? 0 : (amountMinor + weeklyMinor - 1) / weeklyMinor;
    }
}
