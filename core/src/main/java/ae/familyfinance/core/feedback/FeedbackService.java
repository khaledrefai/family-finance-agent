package ae.familyfinance.core.feedback;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.feedback.FeedbackController.Interview;
import ae.familyfinance.core.feedback.FeedbackController.NewFeedback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Saves feedback and interview answers, and adds them up for the app owner. The demo family is never counted. */
@Service
public class FeedbackService {

    /** The monthly prices a parent can pick, in AED per family. 49 means "49 or more". Family Plus is planned at 19. */
    public static final List<Integer> PRICES = List.of(0, 9, 19, 29, 49);
    static final int PLANNED_PRICE = 19;
    static final int MAX_PER_DAY = 10;

    private static final List<String> TRACK = List.of("BANK_APP", "SPREADSHEET", "OTHER_APP", "NOTEBOOK", "IN_MY_HEAD", "NOT_REALLY");
    private static final List<String> USEFUL = List.of("KIDS_ASK", "FREE_UNTIL_PAYDAY", "RECEIPTS", "PRICE_COMPARE", "DINNERS",
            "SUMMARY", "GOALS", "NOTHING_YET");

    private final JdbcClient db;
    private final Set<String> admins;

    public FeedbackService(JdbcClient db, @Value("${app.feedback.admins:}") String admins) {
        this.db = db;
        this.admins = Arrays.stream(admins.split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT)).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }

    public void give(CurrentMember me, NewFeedback f) {
        long today = db.sql("SELECT count(*) FROM app_feedback WHERE member_id = ? AND created_at > now() - interval '1 day'")
                .param(me.memberId()).query(Long.class).single();
        if (today >= MAX_PER_DAY) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Thanks, we have lots from you today. Try again tomorrow.");
        }
        int rating = f.rating();
        if (!me.isParent() && rating != 1 && rating != 3 && rating != 5) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Pick one of the three faces");
        }
        db.sql("""
                INSERT INTO app_feedback (family_id, member_id, role, rating, liked, comment, screen)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """).params(me.familyId(), me.memberId(), me.role().name(), rating, blankToNull(f.liked()),
                blankToNull(f.comment()), blankToNull(f.screen())).update();
    }

    public Optional<Interview> interviewOf(CurrentMember me) {
        return db.sql("""
                SELECT track_today, hardest_part, most_useful, would_pay, max_monthly_aed, worth_paying_for, recommend,
                       follow_up_ok
                FROM parent_interview WHERE member_id = ?
                """).param(me.memberId()).query((rs, n) -> new Interview(rs.getString(1), rs.getString(2),
                rs.getString(3), rs.getString(4), rs.getInt(5), rs.getString(6), rs.getInt(7), rs.getBoolean(8)))
                .optional();
    }

    public void saveInterview(CurrentMember me, Interview a) {
        db.sql("""
                INSERT INTO parent_interview (family_id, member_id, track_today, hardest_part, most_useful, would_pay,
                                              max_monthly_aed, worth_paying_for, recommend, follow_up_ok)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (member_id) DO UPDATE SET
                    track_today = EXCLUDED.track_today, hardest_part = EXCLUDED.hardest_part,
                    most_useful = EXCLUDED.most_useful, would_pay = EXCLUDED.would_pay,
                    max_monthly_aed = EXCLUDED.max_monthly_aed, worth_paying_for = EXCLUDED.worth_paying_for,
                    recommend = EXCLUDED.recommend, follow_up_ok = EXCLUDED.follow_up_ok, updated_at = now()
                """).params(me.familyId(), me.memberId(), a.trackToday(), blankToNull(a.hardestPart()), a.mostUseful(),
                a.wouldPay(), a.maxMonthlyAed(), blankToNull(a.worthPayingFor()), a.recommend(), a.followUpOk())
                .update();
    }

    public boolean isAdmin(CurrentMember me) {
        if (admins.isEmpty()) {
            return false;
        }
        String username = db.sql("SELECT username FROM member WHERE id = ?").param(me.memberId())
                .query(String.class).optional().orElse("");
        return admins.contains(username.toLowerCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------------------------------------ results

    public record Count(String key, long n, int percent) {
    }

    public record Comment(OffsetDateTime at, String role, int rating, String liked, String comment, String screen) {
    }

    public record Results(long families, long interviews, List<Count> wouldPay, List<Count> maxMonthlyAed,
                          long payPlannedPriceOrMore, int payPlannedPriceOrMorePercent, int plannedPriceAed,
                          Integer medianMaxMonthlyAed, Integer nps, Double averageRecommend, List<Count> trackToday,
                          List<Count> mostUseful, List<String> hardestParts, List<String> worthPayingFor,
                          long followUpOk, long parentRatings, Double parentAverage, long kidRatings,
                          Double kidAverage, List<Count> kidLiked, List<Comment> comments, Summary demoTesters) {
    }

    /** The seven questions added up for one group of people (here: those who only tried the demo, from /feedback). */
    public record Summary(long interviews, List<Count> wouldPay, List<Count> maxMonthlyAed, long payPlannedPriceOrMore,
                          int payPlannedPriceOrMorePercent, Integer medianMaxMonthlyAed, Integer nps,
                          Double averageRecommend, List<Count> trackToday, List<Count> mostUseful,
                          List<String> hardestParts, List<String> worthPayingFor, long followUpOk) {
    }

    private List<Row> demoTesterRows() {
        return db.sql("""
                SELECT track_today, hardest_part, most_useful, would_pay, max_monthly_aed, worth_paying_for, recommend,
                       follow_up_ok
                FROM demo_tester_answer ORDER BY created_at DESC
                """).query((rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getInt(5), rs.getString(6), rs.getInt(7), rs.getBoolean(8))).list();
    }

    private static Summary summarize(List<Row> rows) {
        int total = rows.size();
        List<Integer> prices = rows.stream().map(Row::price).sorted().toList();
        long atPlanned = rows.stream().filter(r -> !"NO".equals(r.wouldPay()) && r.price() >= PLANNED_PRICE).count();
        long promoters = rows.stream().filter(r -> r.recommend() >= 9).count();
        long detractors = rows.stream().filter(r -> r.recommend() <= 6).count();
        return new Summary(total,
                counts(List.of("YES", "MAYBE", "NO"), rows.stream().map(Row::wouldPay).toList()),
                counts(PRICES.stream().map(String::valueOf).toList(), rows.stream().map(r -> String.valueOf(r.price())).toList()),
                atPlanned, percent(atPlanned, total),
                prices.isEmpty() ? null : prices.get((prices.size() - 1) / 2),
                total == 0 ? null : (int) Math.round(100.0 * (promoters - detractors) / total),
                total == 0 ? null : round1(rows.stream().mapToInt(Row::recommend).average().orElse(0)),
                counts(TRACK, rows.stream().map(Row::trackToday).toList()),
                counts(USEFUL, rows.stream().map(Row::mostUseful).toList()),
                rows.stream().map(Row::hardestPart).filter(x -> x != null).toList(),
                rows.stream().map(Row::worth).filter(x -> x != null).toList(),
                rows.stream().filter(Row::followUp).count());
    }

    /** Saves one demo tester's answers. Refuses a sixth set from the same address in a day, and over 300 a day in all. */
    public void saveDemoTester(FeedbackController.Interview a, String name, String contact, String ipHash) {
        long fromHere = db.sql("SELECT count(*) FROM demo_tester_answer WHERE ip_hash = ? AND created_at > now() - interval '1 day'")
                .param(ipHash).query(Long.class).single();
        long today = db.sql("SELECT count(*) FROM demo_tester_answer WHERE created_at > now() - interval '1 day'")
                .query(Long.class).single();
        if (fromHere >= 5 || today >= 300) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Thanks, we have lots of answers from here today. Try again tomorrow.");
        }
        db.sql("""
                INSERT INTO demo_tester_answer (track_today, hardest_part, most_useful, would_pay, max_monthly_aed,
                                                worth_paying_for, recommend, follow_up_ok, name, contact, ip_hash)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """).params(a.trackToday(), blankToNull(a.hardestPart()), a.mostUseful(), a.wouldPay(), a.maxMonthlyAed(),
                blankToNull(a.worthPayingFor()), a.recommend(), a.followUpOk(),
                a.followUpOk() ? blankToNull(name) : null, a.followUpOk() ? blankToNull(contact) : null, ipHash).update();
    }

    public String demoTestersCsv() {
        StringBuilder out = new StringBuilder("answered_at,name_if_ok,contact_if_ok,track_today,hardest_part,most_useful,"
                + "would_pay,max_monthly_aed,worth_paying_for,recommend_0_10,follow_up_ok\n");
        db.sql("""
                SELECT created_at, name, contact, track_today, hardest_part, most_useful, would_pay, max_monthly_aed,
                       worth_paying_for, recommend, follow_up_ok
                FROM demo_tester_answer ORDER BY created_at
                """).query((rs, n) -> {
            for (int c = 1; c <= 11; c++) {
                out.append(c > 1 ? "," : "").append(cell(rs.getString(c)));
            }
            return out.append('\n');
        }).list();
        return out.toString();
    }

    private record Row(String trackToday, String hardestPart, String mostUseful, String wouldPay, int price,
                       String worth, int recommend, boolean followUp) {
    }

    private List<Row> realInterviews() {
        return db.sql("""
                SELECT i.track_today, i.hardest_part, i.most_useful, i.would_pay, i.max_monthly_aed,
                       i.worth_paying_for, i.recommend, i.follow_up_ok
                FROM parent_interview i JOIN family f ON f.id = i.family_id
                WHERE NOT f.is_demo ORDER BY i.updated_at DESC
                """).query((rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getInt(5), rs.getString(6), rs.getInt(7), rs.getBoolean(8))).list();
    }

    public Results results() {
        List<Row> rows = realInterviews();
        int total = rows.size();
        long families = db.sql("""
                SELECT count(DISTINCT x.family_id) FROM (
                    SELECT family_id FROM parent_interview UNION SELECT family_id FROM app_feedback) x
                JOIN family f ON f.id = x.family_id WHERE NOT f.is_demo
                """).query(Long.class).single();

        List<Integer> prices = rows.stream().map(Row::price).sorted().toList();
        Integer median = prices.isEmpty() ? null : prices.get((prices.size() - 1) / 2);
        long atPlanned = rows.stream().filter(r -> !"NO".equals(r.wouldPay()) && r.price() >= PLANNED_PRICE).count();
        long promoters = rows.stream().filter(r -> r.recommend() >= 9).count();
        long detractors = rows.stream().filter(r -> r.recommend() <= 6).count();
        Integer nps = total == 0 ? null : (int) Math.round(100.0 * (promoters - detractors) / total);
        Double avgRec = total == 0 ? null : round1(rows.stream().mapToInt(Row::recommend).average().orElse(0));

        record Rating(String role, int rating, String liked) {
        }
        List<Rating> ratings = db.sql("""
                SELECT a.role, a.rating, a.liked FROM app_feedback a JOIN family f ON f.id = a.family_id WHERE NOT f.is_demo
                """).query((rs, n) -> new Rating(rs.getString(1), rs.getInt(2), rs.getString(3))).list();
        List<Rating> parents = ratings.stream().filter(r -> "PARENT".equals(r.role())).toList();
        List<Rating> kids = ratings.stream().filter(r -> "CHILD".equals(r.role())).toList();

        List<Comment> comments = db.sql("""
                SELECT a.created_at, a.role, a.rating, a.liked, a.comment, a.screen
                FROM app_feedback a JOIN family f ON f.id = a.family_id
                WHERE NOT f.is_demo AND a.comment IS NOT NULL ORDER BY a.created_at DESC LIMIT 100
                """).query((rs, n) -> new Comment(rs.getObject(1, OffsetDateTime.class), rs.getString(2), rs.getInt(3),
                rs.getString(4), rs.getString(5), rs.getString(6))).list();

        return new Results(families, total,
                counts(List.of("YES", "MAYBE", "NO"), rows.stream().map(Row::wouldPay).toList()),
                counts(PRICES.stream().map(String::valueOf).toList(), rows.stream().map(r -> String.valueOf(r.price())).toList()),
                atPlanned, percent(atPlanned, total), PLANNED_PRICE, median, nps, avgRec,
                counts(TRACK, rows.stream().map(Row::trackToday).toList()),
                counts(USEFUL, rows.stream().map(Row::mostUseful).toList()),
                rows.stream().map(Row::hardestPart).filter(s -> s != null).toList(),
                rows.stream().map(Row::worth).filter(s -> s != null).toList(),
                rows.stream().filter(Row::followUp).count(),
                parents.size(), average(parents.stream().mapToInt(Rating::rating).toArray()),
                kids.size(), average(kids.stream().mapToInt(Rating::rating).toArray()),
                counts(kids.stream().map(Rating::liked).filter(s -> s != null).distinct().sorted().toList(),
                        kids.stream().map(Rating::liked).filter(s -> s != null).toList()),
                comments, summarize(demoTesterRows()));
    }

    private static List<Count> counts(List<String> keys, List<String> values) {
        Map<String, Long> n = new LinkedHashMap<>();
        keys.forEach(k -> n.put(k, 0L));
        values.forEach(v -> n.merge(v, 1L, Long::sum));
        List<Count> out = new ArrayList<>();
        n.forEach((k, c) -> out.add(new Count(k, c, percent(c, values.size()))));
        return out;
    }

    private static int percent(long part, long whole) {
        return whole == 0 ? 0 : (int) Math.round(100.0 * part / whole);
    }

    private static Double average(int[] values) {
        return values.length == 0 ? null : round1(Arrays.stream(values).average().orElse(0));
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    // ------------------------------------------------------------------------------------------------ CSV

    public String interviewsCsv() {
        StringBuilder out = new StringBuilder("answered_at,family,parent,contact_if_ok,track_today,hardest_part,most_useful,"
                + "would_pay,max_monthly_aed,worth_paying_for,recommend_0_10,follow_up_ok\n");
        db.sql("""
                SELECT i.updated_at, f.name, m.display_name, CASE WHEN i.follow_up_ok THEN m.email END, i.track_today,
                       i.hardest_part, i.most_useful, i.would_pay, i.max_monthly_aed, i.worth_paying_for, i.recommend,
                       i.follow_up_ok
                FROM parent_interview i JOIN family f ON f.id = i.family_id JOIN member m ON m.id = i.member_id
                WHERE NOT f.is_demo ORDER BY i.updated_at
                """).query((rs, n) -> {
            for (int c = 1; c <= 12; c++) {
                out.append(c > 1 ? "," : "").append(cell(rs.getString(c)));
            }
            return out.append('\n');
        }).list();
        return out.toString();
    }

    public String feedbackCsv() {
        StringBuilder out = new StringBuilder("given_at,family,role,rating_1_5,liked,comment,screen\n");
        db.sql("""
                SELECT a.created_at, f.name, a.role, a.rating, a.liked, a.comment, a.screen
                FROM app_feedback a JOIN family f ON f.id = a.family_id
                WHERE NOT f.is_demo ORDER BY a.created_at
                """).query((rs, n) -> {
            for (int c = 1; c <= 7; c++) {
                out.append(c > 1 ? "," : "").append(cell(rs.getString(c)));
            }
            return out.append('\n');
        }).list();
        return out.toString();
    }

    /** One CSV cell: quoted when needed; a leading = + - @ is defused so a spreadsheet never runs it as a formula. */
    static String cell(String v) {
        if (v == null) {
            return "";
        }
        String s = v;
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !s.matches("-?\\d+(\\.\\d+)?")) {
            s = "'" + s;
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            s = "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
