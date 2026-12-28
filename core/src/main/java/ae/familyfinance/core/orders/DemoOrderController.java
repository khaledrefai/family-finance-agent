package ae.familyfinance.core.orders;

import ae.familyfinance.core.audit.AgentRunFilter;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.family.UaeOnly;
import ae.familyfinance.core.orders.DemoOrderService.HomeOrder;
import ae.familyfinance.core.orders.DemoOrderService.OrderView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** "Buy it for me" as a demo order: placed by a parent in the app only, never by an agent. */
@RestController
@RequestMapping("/api/orders")
public class DemoOrderController {

    private static final String AGENT_NO = "Only a parent can place or cancel an order, in the app";
    private final DemoOrderService orders;
    private final UaeOnly uae;

    public DemoOrderController(DemoOrderService orders, UaeOnly uae) {
        this.orders = orders;
        this.uae = uae;
    }

    public record HomeNeedBody(@NotNull UUID needId, @NotNull UUID comparisonId, @NotNull @Size(max = 10) String offerKey,
                               @NotNull UUID paidFromAccountId) {
    }

    /** {@code store}: one shop for everything; null = the cheapest shop for each line. */
    public record GroceriesBody(@Size(max = 10) List<@Size(max = 80) String> extras, @Size(max = 120) String store,
                                @NotNull UUID paidFromAccountId) {
    }

    @GetMapping
    public List<OrderView> recent(@AuthenticationPrincipal Jwt jwt) {
        return orders.recent(CurrentMember.from(jwt));
    }

    @PostMapping("/home-need")
    public HomeOrder homeNeed(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody HomeNeedBody b, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, AGENT_NO);
        return orders.homeNeed(CurrentMember.from(jwt), b.needId(), b.comparisonId(), b.offerKey(), b.paidFromAccountId());
    }

    @PostMapping("/groceries")
    public OrderView groceries(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody GroceriesBody b, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, AGENT_NO);
        CurrentMember me = CurrentMember.from(jwt);
        uae.require(me.familyId(), "Grocery prices come from UAE shops, so they");
        return orders.groceries(me, b.extras() == null ? List.of() : b.extras(), b.store(), b.paidFromAccountId());
    }

    @DeleteMapping("/{id}")
    public OrderView cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, AGENT_NO);
        return orders.cancel(CurrentMember.from(jwt), id);
    }
}
