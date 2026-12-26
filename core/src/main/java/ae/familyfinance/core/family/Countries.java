package ae.familyfinance.core.family;

import java.util.List;
import java.util.Optional;

/**
 * The countries and currencies a family can pick. The UAE with dirhams stays the default (and the demo family's).
 *
 * <p>Only currencies with 2 decimal places are offered, because all money in the app is kept in hundredths
 * (fils, pence, cents). Kuwaiti, Bahraini, Omani and Jordanian money uses 3 decimal places, so those are not
 * offered yet.
 *
 * <p>Some parts of the app only work for families in the UAE paying in dirhams: price search (UAE shops), family
 * outings and events (UAE places), weekly dinners (UAE supermarket prices) and the daily gold price (UAE dirham
 * price). {@link #uaeFeatures(String, String)} says whether a family gets them. Other countries' rules, such as tax,
 * live in their own classes keyed by {@link CountryProfile#code()}.
 */
public final class Countries {

    public static final String UAE = "AE";
    public static final String DIRHAM = "AED";

    /** {@code code} is ISO 3166 alpha-2, {@code currency} the usual ISO 4217 currency there. */
    public record CountryProfile(String code, String name, String currency) {
    }

    public record CurrencyOption(String code, String name) {
    }

    public static final List<CountryProfile> ALL = List.of(
            new CountryProfile("AE", "United Arab Emirates", "AED"),
            new CountryProfile("SA", "Saudi Arabia", "SAR"),
            new CountryProfile("QA", "Qatar", "QAR"),
            new CountryProfile("EG", "Egypt", "EGP"),
            new CountryProfile("GB", "United Kingdom", "GBP"),
            new CountryProfile("IE", "Ireland", "EUR"),
            new CountryProfile("DE", "Germany", "EUR"),
            new CountryProfile("FR", "France", "EUR"),
            new CountryProfile("NL", "Netherlands", "EUR"),
            new CountryProfile("US", "United States", "USD"),
            new CountryProfile("CA", "Canada", "CAD"),
            new CountryProfile("AU", "Australia", "AUD"),
            new CountryProfile("IN", "India", "INR"),
            new CountryProfile("PK", "Pakistan", "PKR"));

    public static final List<CurrencyOption> CURRENCIES = List.of(
            new CurrencyOption("AED", "UAE dirham"),
            new CurrencyOption("SAR", "Saudi riyal"),
            new CurrencyOption("QAR", "Qatari riyal"),
            new CurrencyOption("EGP", "Egyptian pound"),
            new CurrencyOption("GBP", "British pound"),
            new CurrencyOption("EUR", "Euro"),
            new CurrencyOption("USD", "US dollar"),
            new CurrencyOption("CAD", "Canadian dollar"),
            new CurrencyOption("AUD", "Australian dollar"),
            new CurrencyOption("INR", "Indian rupee"),
            new CurrencyOption("PKR", "Pakistani rupee"));

    private Countries() {
    }

    public static Optional<CountryProfile> find(String code) {
        if (code == null) {
            return Optional.empty();
        }
        String c = code.trim().toUpperCase(java.util.Locale.ROOT);
        return ALL.stream().filter(p -> p.code().equals(c)).findFirst();
    }

    public static Optional<CurrencyOption> currency(String code) {
        if (code == null) {
            return Optional.empty();
        }
        String c = code.trim().toUpperCase(java.util.Locale.ROOT);
        return CURRENCIES.stream().filter(o -> o.code().equals(c)).findFirst();
    }

    public static String name(String code) {
        return find(code).map(CountryProfile::name).orElse(code);
    }

    /** Price search, outings, weekly dinners and the daily gold price: UAE families paying in dirhams only. */
    public static boolean uaeFeatures(String country, String currency) {
        return UAE.equals(country) && DIRHAM.equals(currency);
    }
}
