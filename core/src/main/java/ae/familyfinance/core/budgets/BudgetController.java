package ae.familyfinance.core.budgets;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.budgets.BudgetEngine.Month;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import ae.familyfinance.core.budgets.BudgetService.Spending;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/budgets")
public class BudgetController {

    private final BudgetService budgets;
    private final BucketSpendService byBucket;

    public BudgetController(BudgetService budgets, BucketSpendService byBucket) {
        this.budgets = budgets;
        this.byBucket = byBucket;
    }

    /** This month's planned, spent and left for each money bucket, with its budgets underneath. */
    @GetMapping("/by-bucket")
    public BucketSpendEngine.Table byBucket(@AuthenticationPrincipal Jwt jwt) {
        return byBucket.table(CurrentMember.from(jwt));
    }

    /** This month's family budgets: spent so far, the limit, and the overspend alerts. */
    @GetMapping
    public Month month(@AuthenticationPrincipal Jwt jwt) {
        return budgets.month(CurrentMember.from(jwt));
    }

    /** Everything paid out in one month (this one by default): budgets, other categories and bills marked paid. */
    @GetMapping("/all-out")
    public BudgetEngine.AllOut allOut(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String month) {
        return budgets.allOut(CurrentMember.from(jwt), budgets.month(month));
    }

    /** Every payment in one budget this month (or one of the 3 before): what the bar adds up, with receipt lines. */
    @GetMapping("/{category}/spending")
    public Spending spending(@AuthenticationPrincipal Jwt jwt, @PathVariable String category,
                             @RequestParam(required = false) String month) {
        return budgets.spending(CurrentMember.from(jwt), category, budgets.month(month));
    }
}
