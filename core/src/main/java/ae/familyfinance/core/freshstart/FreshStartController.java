package ae.familyfinance.core.freshstart;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.freshstart.FreshStartEngine.Plan;
import ae.familyfinance.core.freshstart.FreshStartEngine.Progress;
import ae.familyfinance.core.freshstart.FreshStartService.Count;
import ae.familyfinance.core.freshstart.FreshStartService.Started;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** "Start over": a fresh plan until pay day from what is really in the accounts now. Parents only. */
@RestController
@RequestMapping("/api/fresh-start")
public class FreshStartController {

    private final FreshStartService service;

    public FreshStartController(FreshStartService service) {
        this.service = service;
    }

    public record CountBody(@NotNull UUID accountId, @Size(max = 20) String balance) {
    }

    /** {@code payIn}: when a pay day has come, whether that pay is already in what was typed (null = not asked). */
    public record CountsBody(@NotNull @Size(max = 20) List<@Valid CountBody> accounts, Boolean payIn) {
        List<Count> counts() {
            return accounts.stream().map(a -> new Count(a.accountId(), a.balance())).toList();
        }
    }

    /** The fresh plan for these balances, without saving anything. */
    @PostMapping("/preview")
    public Plan preview(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CountsBody b) {
        return service.preview(CurrentMember.from(jwt), b.counts(), Boolean.TRUE.equals(b.payIn()));
    }

    /** Start over: save the balances, the spending the app can't place, and the fresh plan. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Started start(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CountsBody b) {
        return service.start(CurrentMember.from(jwt), b.counts(), Boolean.TRUE.equals(b.payIn()));
    }

    /** The open fresh plan and how it is going; 204 when there is none. */
    @GetMapping
    public ResponseEntity<Progress> current(@AuthenticationPrincipal Jwt jwt) {
        return service.current(CurrentMember.from(jwt)).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void end(@AuthenticationPrincipal Jwt jwt) {
        service.end(CurrentMember.from(jwt));
    }
}
