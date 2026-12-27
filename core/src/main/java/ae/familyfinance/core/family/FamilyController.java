package ae.familyfinance.core.family;

import ae.familyfinance.core.audit.AgentRunFilter;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.family.PlaceService.NewPlace;
import ae.familyfinance.core.family.PlaceService.PlaceView;
import ae.familyfinance.core.family.PlaceService.Preview;
import ae.familyfinance.core.feedback.FeedbackService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class FamilyController {

    private final MemberRepository members;
    private final FamilyRepository families;
    private final FeedbackService feedback;
    private final PlaceService place;

    public FamilyController(MemberRepository members, FamilyRepository families, FeedbackService feedback,
                            PlaceService place) {
        this.members = members;
        this.families = families;
        this.feedback = feedback;
        this.place = place;
    }

    /** {@code rate} is what 1 of the old currency is in the new one, as the parent typed it ("0.22"). */
    public record PlaceBody(@Size(max = 2) String country, @Size(max = 3) String currency, PlaceService.How how,
                            @Size(max = 20) String rate) {
        NewPlace toNew() {
            return new NewPlace(country, currency, how, rate);
        }
    }

    public record MeResponse(UUID memberId, String displayName, Role role, AgeBand ageBand,
                             UUID familyId, String familyName, String currency, String country, boolean uaeFeatures,
                             boolean setupDone, boolean demo,
                             boolean feedbackAdmin, String plan) {
    }

    /** {@code username} is only filled in for a child, and only when a parent asks: kids forget their login name. */
    public record MemberView(UUID id, String displayName, Role role, AgeBand ageBand, String username) {
    }

    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal Jwt jwt) {
        CurrentMember current = CurrentMember.from(jwt);
        Member m = members.findById(current.memberId()).orElseThrow();
        Family f = families.findById(current.familyId()).orElseThrow();
        return new MeResponse(m.getId(), m.getDisplayName(), m.getRole(), m.getAgeBand(),
                f.getId(), f.getName(), f.getCurrency(), f.getCountry().trim(),
                Countries.uaeFeatures(f.getCountry().trim(), f.getCurrency().trim()), f.isSetupDone(), f.isDemo(),
                feedback.isAdmin(current), f.isPlus() ? "PLUS" : "FREE");
    }

    /**
     * Everyone in the family can see who is in it: names, roles and age bands. A parent also sees each child's
     * login name, so they can tell a kid who forgot it. Nobody ever sees a password, only a parent can set a new one.
     */
    @GetMapping("/family/members")
    public List<MemberView> members(@AuthenticationPrincipal Jwt jwt) {
        CurrentMember current = CurrentMember.from(jwt);
        return members.findByFamilyIdOrderByRoleDescDisplayNameAsc(current.familyId()).stream()
                .map(m -> new MemberView(m.getId(), m.getDisplayName(), m.getRole(), m.getAgeBand(),
                        current.isParent() && m.getRole() == Role.CHILD ? m.getUsername() : null))
                .toList();
    }

    /** The family's country and currency, the lists to pick from, and what only works in the UAE. Parents only. */
    @GetMapping("/family/place")
    public PlaceView place(@AuthenticationPrincipal Jwt jwt) {
        return place.view(CurrentMember.from(jwt));
    }

    /** What a few of the family's amounts would become, before the parent saves the change. */
    @PostMapping("/family/place/preview")
    public Preview previewPlace(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PlaceBody b) {
        return place.preview(CurrentMember.from(jwt), b.toNew());
    }

    /** A parent changes the country or currency. Never through an agent. */
    @PutMapping("/family/place")
    public PlaceView changePlace(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PlaceBody b,
                                 HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "Only a parent can change the country or currency, in the app");
        return place.change(CurrentMember.from(jwt), b.toNew());
    }
}
