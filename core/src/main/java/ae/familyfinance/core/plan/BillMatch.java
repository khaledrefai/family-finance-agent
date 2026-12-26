package ae.familyfinance.core.plan;

import ae.familyfinance.core.plan.CashflowEngine.CommitmentFact;
import ae.familyfinance.core.plan.CashflowEngine.Dated;
import ae.familyfinance.core.plan.CashflowEngine.Paid;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Which bill a payment a parent recorded pays, so the plan doesn't take that bill off again after the money already
 * left the account (khaled, 26 Dec 2026: "I paid the rent 10,000 from ENBD" in Chat). Plain Java, no database.
 *
 * <p>A regular bill payment matches when the words name the bill (its name, or a usual word for its kind, like
 * "dewa" for utilities), the amount is close to that payment's amount, and it is due from 10 days before the payment
 * to 35 days after it (paid late, on time, or early from last month's pay). Not one already marked paid. The nearest
 * date wins. Nothing matches when it isn't clear: the parent can still tap Paid on Today.
 */
public final class BillMatch {

    static final int DAYS_BEFORE = 10;
    static final int DAYS_AFTER = 35;

    private static final Map<CommitmentKind, List<String>> KIND_WORDS = Map.of(
            CommitmentKind.RENT, List.of("rent", "landlord", "cheque"),
            CommitmentKind.UTILITY, List.of("dewa", "sewa", "addc", "fewa", "electricity", "water", "utilities", "utility"),
            CommitmentKind.TELECOM, List.of("du", "etisalat", "e&", "internet", "wifi", "phone bill", "mobile bill"),
            CommitmentKind.SCHOOL_FEES, List.of("school", "tuition", "fees"),
            CommitmentKind.LOAN, List.of("loan", "instalment", "installment", "emi", "mortgage"),
            CommitmentKind.INSURANCE, List.of("insurance"));

    /** The bill payment matched: which bill, which of its dates, and its amount. */
    public record Match(UUID commitmentId, String name, LocalDate dueOn, long amountMinor) {
    }

    private BillMatch() {
    }

    public static Match find(List<CommitmentFact> bills, Set<Paid> alreadyPaid, LocalDate paidOn, long amountMinor,
                             String description, String merchant) {
        String text = (" " + (description == null ? "" : description) + " " + (merchant == null ? "" : merchant) + " ")
                .toLowerCase(Locale.ROOT);
        Match best = null;
        long bestDays = Long.MAX_VALUE;
        for (CommitmentFact c : bills) {
            if (!c.frequency().isRegular() || !names(c, text)) {
                continue;
            }
            for (Dated d : CashflowEngine.occurrences(c, paidOn.minusDays(DAYS_BEFORE), paidOn.plusDays(DAYS_AFTER))) {
                if (alreadyPaid.contains(new Paid(c.id(), d.on())) || !close(amountMinor, d.minor(), c.estimate())) {
                    continue;
                }
                long days = Math.abs(ChronoUnit.DAYS.between(paidOn, d.on()));
                if (days < bestDays) {
                    bestDays = days;
                    best = new Match(c.id(), c.name(), d.on(), d.minor());
                }
            }
        }
        return best;
    }

    /** The words name this bill: a word of its name (3 letters or more), or a usual word for its kind. */
    static boolean names(CommitmentFact c, String text) {
        for (String w : c.name().toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}&]+")) {
            if (w.length() >= 3 && !w.equals("the") && !w.equals("and") && has(text, w)) {
                return true;
            }
        }
        return KIND_WORDS.getOrDefault(c.kind(), List.of()).stream().anyMatch(w -> has(text, w));
    }

    private static boolean has(String text, String word) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(word) + "(?![\\p{L}\\p{N}])").matcher(text).find();
    }

    /** Within 15% of the bill (40% for a bill that is an estimate, like DEWA). */
    static boolean close(long paid, long due, boolean estimate) {
        if (due <= 0) {
            return false;
        }
        long diff = Math.abs(paid - due);
        return diff * 100 <= due * (estimate ? 40L : 15L);
    }
}
