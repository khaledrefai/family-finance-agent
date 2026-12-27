package ae.familyfinance.core.overview;

import ae.familyfinance.core.accounts.AccountService;
import ae.familyfinance.core.accounts.AccountService.AccountView;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.budgets.BudgetEngine;
import ae.familyfinance.core.budgets.BudgetService;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.family.Member;
import ae.familyfinance.core.family.MemberRepository;
import ae.familyfinance.core.overview.OverviewEngine.AccountIn;
import ae.familyfinance.core.overview.OverviewEngine.BudgetIn;
import ae.familyfinance.core.overview.OverviewEngine.DueIn;
import ae.familyfinance.core.overview.OverviewEngine.Facts;
import ae.familyfinance.core.overview.OverviewEngine.GoalIn;
import ae.familyfinance.core.overview.OverviewEngine.Overview;
import ae.familyfinance.core.overview.OverviewEngine.RequestIn;
import ae.familyfinance.core.plan.Cashflow;
import ae.familyfinance.core.plan.PlanService;
import ae.familyfinance.core.plan.PlanService.GoalView;
import ae.familyfinance.core.plan.Tier;
import ae.familyfinance.core.requests.RequestService;
import ae.familyfinance.core.requests.RequestStatus;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Gathers the figures the big picture needs from the engines that already work them out. Parents only. */
@Service
public class OverviewService {

    private final AccountService accounts;
    private final BudgetService budgets;
    private final PlanService plan;
    private final RequestService requests;
    private final MemberRepository members;
    private final Clock clock;

    public OverviewService(AccountService accounts, BudgetService budgets, PlanService plan, RequestService requests,
                           MemberRepository members, Clock clock) {
        this.accounts = accounts;
        this.budgets = budgets;
        this.plan = plan;
        this.requests = requests;
        this.members = members;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Overview overview(CurrentMember me) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can see the family's money");
        }
        List<AccountView> acc = accounts.list(me);
        BudgetEngine.Month month = budgets.month(me);
        BudgetEngine.AllOut allOut = budgets.allOut(me, java.time.YearMonth.now(clock));
        Cashflow cash = plan.cashflow(me);
        // The family goal (Good life) comes first, as on Today; the emergency buffer and the rest follow
        List<GoalView> goals = plan.goals(me).stream()
                .sorted(Comparator.comparingInt((GoalView g) -> g.tier() == Tier.GOOD_LIFE ? 0 : 1)).toList();
        Map<UUID, String> names = members.findByFamilyIdOrderByRoleDescDisplayNameAsc(me.familyId()).stream()
                .collect(Collectors.toMap(Member::getId, Member::getDisplayName, (a, b) -> a));

        var until = cash.untilNextIncome();
        Facts f = new Facts(LocalDate.now(clock), cash.currency(),
                acc.stream().map(a -> new AccountIn(a.kind(), a.label(), a.balance().minor(),
                        a.bill() != null && !a.bill().ok(), a.bill() == null ? null : a.bill().dueOn(),
                        a.bill() == null || a.bill().shortBy() == null ? 0 : a.bill().shortBy().minor())).toList(),
                allOut.total().minor(), month.spent().minor(), month.limit().minor(),
                month.lines().stream().map(l -> new BudgetIn(l.label(), l.state().name(),
                        l.over() == null ? 0 : l.over().minor(), l.alert())).toList(),
                goals.stream().map(g -> new GoalIn(g.name(), g.saved().minor(), g.target().minor())).toList(),
                until == null || until.free() == null ? null : until.free().minor(),
                until == null || until.payPending() == null || until.payPending().isEmpty() ? null
                        : until.payPending().get(0).name(),
                until == null || until.dues() == null ? List.of()
                        : until.dues().stream().map(d -> new DueIn(d.name(), d.on(), d.amount().minor())).toList(),
                requests.list(me).stream()
                        .filter(r -> r.getStatus() == RequestStatus.PENDING && !r.getRequesterId().equals(me.memberId()))
                        .map(r -> new RequestIn(names.getOrDefault(r.getRequesterId(), "Someone"), r.getTitle(),
                                r.getAmountMinor())).toList());
        return OverviewEngine.overview(f);
    }
}
