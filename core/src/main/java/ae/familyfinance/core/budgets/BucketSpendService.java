package ae.familyfinance.core.budgets;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.budgets.BucketSpendEngine.Cat;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.plan.BucketEngine.Buckets;
import ae.familyfinance.core.plan.BucketKind;
import ae.familyfinance.core.plan.PlanService;
import ae.familyfinance.core.plan.RecordStatus;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * This month's planned, spent and left for each money bucket, with the budgets under it (GET /api/budgets/by-bucket).
 * Planned comes from the money buckets; spent is the same payments as "Everything paid out": not duplicates, not
 * moves between boxes, not the kids' own spending. A payment that pays a bill counts under Commitments only.
 */
@Service
public class BucketSpendService {

    private final JdbcClient db;
    private final PlanService plan;
    private final Clock clock;

    public BucketSpendService(JdbcClient db, PlanService plan, Clock clock) {
        this.db = db;
        this.plan = plan;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public BucketSpendEngine.Table table(CurrentMember me) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can see the family's budgets");
        }
        var family = me.familyId();
        Buckets buckets = plan.buckets(me);
        String currency = db.sql("SELECT currency FROM family WHERE id = ?").param(family).query(String.class).single();
        Map<BucketKind, Money> planned = new EnumMap<>(BucketKind.class);
        buckets.buckets().forEach(b -> planned.put(b.kind(), new Money(b.amount().minor(), currency)));

        LocalDate today = LocalDate.now(clock);
        LocalDate from = today.withDayOfMonth(1);
        Map<String, Long> limits = new LinkedHashMap<>();
        db.sql("""
                SELECT category, limit_minor FROM budget
                WHERE family_id = ? AND member_id IS NULL AND period = 'MONTHLY'
                """).param(family).query((rs, n) -> limits.put(rs.getString(1), rs.getLong(2))).list();
        Map<String, Long> spent = new LinkedHashMap<>();
        db.sql("""
                SELECT coalesce(t.category, 'OTHER'), coalesce(sum(t.amount_minor), 0)
                FROM ledger_transaction t LEFT JOIN member m ON m.id = t.member_id
                WHERE t.family_id = ? AND t.direction = 'DEBIT' AND t.duplicate_of_id IS NULL
                  AND t.transfer_to_account_id IS NULL AND (m.id IS NULL OR m.role = 'PARENT')
                  AND t.occurred_on BETWEEN ? AND ?
                  AND NOT EXISTS (SELECT 1 FROM commitment_paid p WHERE p.ledger_transaction_id = t.id)
                GROUP BY 1
                """).params(family, from, today)
                .query((rs, n) -> spent.put(rs.getString(1), rs.getLong(2))).list();
        List<Cat> cats = new ArrayList<>();
        limits.forEach((c, limit) -> cats.add(new Cat(c, BudgetService.label(c), limit, spent.getOrDefault(c, 0L))));
        spent.forEach((c, s) -> {
            if (!limits.containsKey(c)) cats.add(new Cat(c, BudgetService.label(c), null, s));
        });

        // The kids' pocket money budgets (one per child, usually weekly), as a month: 52 weeks over 12 months
        long pocket = db.sql("""
                SELECT period, limit_minor FROM budget
                WHERE family_id = ? AND member_id IS NOT NULL AND category = 'POCKET_MONEY'
                """).param(family)
                .query((rs, n) -> "WEEKLY".equals(rs.getString(1))
                        ? new Money(rs.getLong(2), currency).scaled(52, 12).minor() : rs.getLong(2))
                .list().stream().mapToLong(Long::longValue).sum();
        long[] bills = db.sql("""
                SELECT count(*), coalesce(sum(p.amount_minor), 0)
                FROM commitment_paid p JOIN commitment c ON c.id = p.commitment_id
                WHERE c.family_id = ? AND p.paid_on BETWEEN ? AND ? AND p.amount_minor > 0
                """).params(family, from, today).query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).single();
        long[] goals = db.sql("""
                SELECT coalesce(sum(saved_minor), 0), coalesce(sum(target_minor), 0)
                FROM goal WHERE family_id = ? AND member_id IS NULL AND status = 'ACTIVE'
                """).param(family).query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).single();

        String month = today.getMonth().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH);
        return BucketSpendEngine.table(new BucketSpendEngine.In(month, buckets.status() == RecordStatus.ACTIVE,
                currency, planned, cats, pocket, bills[1], (int) bills[0], goals[0], goals[1]));
    }
}
