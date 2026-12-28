package ae.familyfinance.core.homeneeds;

import ae.familyfinance.core.audit.AgentRunFilter;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.family.UaeOnly;
import ae.familyfinance.core.homeneeds.HomeNeedsService.Board;
import ae.familyfinance.core.homeneeds.HomeNeedsService.Bought;
import ae.familyfinance.core.homeneeds.HomeNeedsService.Priced;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;
import java.util.UUID;

/** Home needs put off for lack of money: which fit now, the best price, and "I bought it". Parents only. */
@RestController
@RequestMapping("/api/home-needs")
public class HomeNeedsController {

    private final HomeNeedsService needs;
    private final UaeOnly uae;

    public HomeNeedsController(HomeNeedsService needs, UaeOnly uae) {
        this.needs = needs;
        this.uae = uae;
    }

    /** {@code plannedFor}: the month it was first planned for (yyyy-MM, default this month). */
    public record AddBody(@NotBlank @Size(max = 120) String name, @Size(max = 20) String estimate,
                          @DateTimeFormat(pattern = "yyyy-MM") YearMonth plannedFor) {
    }

    public record ChangeBody(@Size(max = 120) String name, @Size(max = 20) String estimate, boolean up) {
    }

    public record PriceBody(UUID paidFromAccountId) {
    }

    /** From an offer of the need's price search ({@code comparisonId} + {@code offerKey}), or what was paid. */
    public record BoughtBody(UUID comparisonId, @Size(max = 10) String offerKey, @Size(max = 20) String amount,
                             @Size(max = 80) String store, @NotNull UUID paidFromAccountId) {
    }

    @GetMapping
    public Board board(@AuthenticationPrincipal Jwt jwt) {
        return needs.board(CurrentMember.from(jwt));
    }

    @PostMapping
    public Board add(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AddBody b) {
        return needs.add(CurrentMember.from(jwt), b.name(), b.estimate(), b.plannedFor());
    }

    @PatchMapping("/{id}")
    public Board change(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody ChangeBody b) {
        return needs.change(CurrentMember.from(jwt), id, b.name(), b.estimate(), b.up());
    }

    @DeleteMapping("/{id}")
    public Board remove(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return needs.remove(CurrentMember.from(jwt), id);
    }

    /** The best price in UAE shops for the need, kept on it, and checked against the free cash and the card. */
    @PostMapping("/{id}/prices")
    public Priced price(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody(required = false) PriceBody b) {
        CurrentMember me = CurrentMember.from(jwt);
        uae.require(me.familyId(), "Price search looks in UAE shops, so it");
        return needs.price(me, id, b == null ? null : b.paidFromAccountId());
    }

    /** Records the HOME payment, in the app only (an agent can't spend the family's money). */
    @PostMapping("/{id}/bought")
    public Bought bought(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody BoughtBody b,
                         HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "Only a parent can record a home purchase, in the app");
        return needs.bought(CurrentMember.from(jwt), id, b.comparisonId(), b.offerKey(), b.amount(), b.store(),
                b.paidFromAccountId());
    }

    @DeleteMapping("/{id}/bought")
    public Board undo(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "Only a parent can undo a home purchase, in the app");
        return needs.undoBought(CurrentMember.from(jwt), id);
    }
}
