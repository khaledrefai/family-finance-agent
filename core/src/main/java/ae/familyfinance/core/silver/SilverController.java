package ae.familyfinance.core.silver;

import ae.familyfinance.core.audit.AgentRunFilter;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.silver.SilverService.Price;
import ae.familyfinance.core.silver.SilverService.SilverView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Kids saving for a silver coin. Who may do what is checked in the service; agents can only read. */
@RestController
@RequestMapping("/api/silver")
public class SilverController {

    private final SilverService silver;

    public SilverController(SilverService silver) {
        this.silver = silver;
    }

    public record AmountBody(@NotNull @Size(max = 20) String amount) {
    }

    public record BoughtBody(@NotNull @Size(max = 20) String paid, LocalDate boughtOn) {
    }

    public record PriceBody(@NotNull @Size(max = 20) String perOunce) {
    }

    /** My silver jar and coins, or (a parent) a child's: {@code ?memberId=}. */
    @GetMapping
    public SilverView mine(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) UUID memberId) {
        return silver.view(CurrentMember.from(jwt), memberId);
    }

    /** Every child's silver, for a parent. */
    @GetMapping("/family")
    public List<SilverView> family(@AuthenticationPrincipal Jwt jwt) {
        return silver.family(CurrentMember.from(jwt));
    }

    /** A child puts wallet money into their silver jar. */
    @PostMapping("/save")
    public SilverView save(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AmountBody b, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "A child moves their own money into the silver jar, in the app");
        return silver.save(CurrentMember.from(jwt), b.amount());
    }

    /** A child takes money back out of their silver jar. */
    @PostMapping("/take-back")
    public SilverView takeBack(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AmountBody b, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "A child takes money out of the silver jar, in the app");
        return silver.takeBack(CurrentMember.from(jwt), b.amount());
    }

    /** A parent bought the coin for a child with the child's jar. */
    @PostMapping("/{memberId}/bought")
    public SilverView bought(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID memberId,
                             @Valid @RequestBody BoughtBody b, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "Only a parent records a silver coin, in the app");
        return silver.bought(CurrentMember.from(jwt), memberId, b.paid(), b.boughtOn());
    }

    /** Today's price of a 1-ounce coin as a parent read it at the shop. */
    @PostMapping("/price")
    public Price price(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PriceBody b, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "Only a parent sets the silver price, in the app");
        return silver.setPrice(CurrentMember.from(jwt), b.perOunce());
    }
}
