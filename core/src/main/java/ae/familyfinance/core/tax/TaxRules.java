package ae.familyfinance.core.tax;

import java.time.LocalDate;
import java.time.MonthDay;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the app says about tax in each country, and the usual due dates the tax pot counts down to. Keyed by the
 * family's country code (ISO 3166 alpha-2, {@code family.country}). This is plain information with a link to the
 * official page, never advice: the app doesn't work out anyone's tax and never suggests a rate. Each country has the
 * day its facts were last checked; a country without its own entry gets the general wording and the parent types
 * their own due date.
 */
public final class TaxRules {

    public record Source(String label, String url) {
    }

    /**
     * @param known         false for a country without its own entry (general wording, no dates)
     * @param noPersonalTax true where there is no personal income tax at all (the UAE)
     * @param dueDates      the usual yearly dates tax is paid on (an empty list: the parent types their own)
     */
    public record Rule(String country, boolean known, boolean noPersonalTax, String headline, String detail,
                       List<MonthDay> dueDates, String dueNote, List<Source> sources, LocalDate checkedOn) {
    }

    static final String NOT_ADVICE = "This is general information, not tax advice. The app never works out your tax: "
            + "you choose the share to keep, and a tax adviser or the tax office can tell you the right amount.";

    private static final LocalDate CHECKED = LocalDate.of(2026, 12, 26);

    private static final Map<String, Rule> RULES = Map.of(
            "AE", new Rule("AE", true, true,
                    "There is no personal income tax in the UAE",
                    "Salary, savings and property income aren't taxed. If you run a business yourself (freelance or "
                            + "a sole establishment), corporate tax applies once that business's turnover goes over "
                            + "AED 1 million in a calendar year. The return and payment are due 9 months after the year "
                            + "ends. Most families don't need a tax pot.",
                    List.of(MonthDay.of(9, 30)), "Corporate tax for a calendar year is due by 30 September of the next year",
                    List.of(new Source("UAE Ministry of Finance: natural persons and corporate tax",
                                    "https://mof.gov.ae/en/news/ministry-of-finance-announces-issuance-of-uae-cabinet-decision-on-treatment-of-natural-persons-undertaking-a-business-or-business-activity/"),
                            new Source("Federal Tax Authority: corporate tax for natural persons",
                                    "https://www.tax.gov.ae/en/taxes/corporate.tax/corporate.tax.topics/basis.of.taxation.natural.person.aspx")),
                    CHECKED),
            "GB", new Rule("GB", true, false,
                    "Tax on a salary is taken out by the employer (PAYE)",
                    "If you're self-employed or have other untaxed income, you pay through Self Assessment. Any tax "
                            + "owed for the last tax year, and the first payment on account, are due 31 January. The "
                            + "second payment on account is due 31 July.",
                    List.of(MonthDay.of(1, 31), MonthDay.of(7, 31)), "Self Assessment: 31 January and 31 July",
                    List.of(new Source("GOV.UK: Self Assessment payment deadlines",
                            "https://www.gov.uk/pay-self-assessment-tax-bill/deadlines")),
                    CHECKED),
            "US", new Rule("US", true, false,
                    "Tax on wages is usually withheld by the employer",
                    "Self-employed people and others without enough withholding usually pay estimated tax four times "
                            + "a year. When a date falls on a weekend or holiday, it moves to the next working day.",
                    List.of(MonthDay.of(1, 15), MonthDay.of(4, 15), MonthDay.of(6, 15), MonthDay.of(9, 15)),
                    "Estimated tax: 15 April, 15 June, 15 September and 15 January",
                    List.of(new Source("IRS: estimated tax questions and due dates", "https://www.irs.gov/node/19296")),
                    CHECKED),
            "CA", new Rule("CA", true, false,
                    "Tax on a salary is taken off at source by the employer",
                    "Self-employed people may need to pay instalments on 15 March, 15 June, 15 September and "
                            + "15 December. Any balance owed for the year is due 30 April, even though self-employed "
                            + "people can file until 15 June.",
                    List.of(MonthDay.of(3, 15), MonthDay.of(4, 30), MonthDay.of(6, 15), MonthDay.of(9, 15), MonthDay.of(12, 15)),
                    "Instalments in March, June, September and December, and the balance by 30 April",
                    List.of(new Source("Canada.ca: tax deadlines for businesses and self-employed individuals",
                            "https://www.canada.ca/en/services/taxes/resources-for-small-and-medium-businesses/2026-tax-deadlines-canadian-businesses-self-employed-individuals.html")),
                    CHECKED));

    private TaxRules() {
    }

    /** The rule for a country code; unknown or empty codes get the general rule. */
    public static Rule forCountry(String country) {
        String code = country == null ? "" : country.trim().toUpperCase(Locale.ROOT);
        Rule rule = RULES.get(code);
        return rule != null ? rule : new Rule(code, false, false,
                "We don't have this country's tax dates yet",
                "If tax isn't taken out of some of your pay, you can still keep a share of it aside. Type the date "
                        + "your tax is due and the pot counts down to it.",
                List.of(), null, List.of(), null);
    }

    /** The next usual due date on or after {@code today}, or null when the country has none. */
    public static LocalDate nextDue(Rule rule, LocalDate today) {
        LocalDate best = null;
        for (MonthDay md : rule.dueDates()) {
            LocalDate d = md.atYear(today.getYear());
            if (d.isBefore(today)) {
                d = md.atYear(today.getYear() + 1);
            }
            if (best == null || d.isBefore(best)) {
                best = d;
            }
        }
        return best;
    }
}
