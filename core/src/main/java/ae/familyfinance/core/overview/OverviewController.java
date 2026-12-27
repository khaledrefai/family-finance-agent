package ae.familyfinance.core.overview;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.overview.OverviewEngine.Overview;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OverviewController {

    private final OverviewService service;

    public OverviewController(OverviewService service) {
        this.service = service;
    }

    /** The big picture on a parent's Today: money you have, spent this month, saved, and the one next step. */
    @GetMapping("/api/overview")
    public Overview overview(@AuthenticationPrincipal Jwt jwt) {
        return service.overview(CurrentMember.from(jwt));
    }
}
