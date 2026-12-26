package ae.familyfinance.core.plan;

import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.money.Money;
import org.springframework.http.HttpStatus;

/**
 * Amounts arrive as the text a person (or an agent copying them) typed: "30000", "30,000", "7.50".
 * The core turns them into fils; nobody else converts money.
 */
public final class Amounts {

    /** 10 million (AED, GBP, USD...): far above any family bill, low enough to catch a typo with extra zeros. */
    static final long MAX_MINOR = 1_000_000_000L;

    /** Currencies where everyday sums run into the millions get 100 times more room (a flat in rupees). */
    private static final java.util.Set<String> LARGE_UNITS = java.util.Set.of("INR", "PKR", "EGP");

    /** A currency word or sign before or after the number: "AED 12", "12 dirhams", "£12", "GBP 12", "12 usd". */
    private static final String CURRENCY_WORD = "(aed|dhs?|dirhams?|[a-z]{3}|[£$€]|rs\\.?)";

    static long maxMinor(String currency) {
        return LARGE_UNITS.contains(currency) ? MAX_MINOR * 100 : MAX_MINOR;
    }

    private Amounts() {
    }

    public static Money parse(String text, String currency, String what) {
        if (text == null || text.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Please give the " + what);
        }
        String cleaned = text.trim().replaceFirst("(?i)^" + CURRENCY_WORD + "\\s*", "")
                .replaceFirst("(?i)\\s*" + CURRENCY_WORD + "$", "").replace(",", "").replace(" ", "");
        Money amount;
        try {
            amount = Money.ofMajor(cleaned, currency);
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "I couldn't read the " + what + " \"" + text + "\"");
        }
        if (amount.minor() <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The " + what + " must be more than zero");
        }
        if (amount.minor() > maxMinor(currency)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The " + what + " looks too big. Check the number of zeros");
        }
        return amount;
    }

    public static Money parseOptional(String text, String currency, String what) {
        return text == null || text.isBlank() ? null : parse(text, currency, what);
    }
}
