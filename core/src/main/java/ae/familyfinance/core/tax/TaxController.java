package ae.familyfinance.core.tax;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.tax.TaxService.NewPayment;
import ae.familyfinance.core.tax.TaxService.SettingsEdit;
import ae.familyfinance.core.tax.TaxService.ShareEdit;
import ae.familyfinance.core.tax.TaxService.TaxView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/** The tax pot: a share kept from pay that tax isn't taken out of, counted down to the due date. Parents only. */
@RestController
@RequestMapping("/api/tax")
public class TaxController {

    private final TaxService service;

    public TaxController(TaxService service) {
        this.service = service;
    }

    public record ShareBody(Integer pct, LocalDate since) {
    }

    public record PaymentBody(@Size(max = 20) String amount, LocalDate paidOn, @Size(max = 120) String note) {
    }

    public record SettingsBody(Boolean keptApart, LocalDate ownDueOn) {
    }

    @GetMapping
    public TaxView view(@AuthenticationPrincipal Jwt jwt) {
        return service.view(CurrentMember.from(jwt));
    }

    /** {@code pct} 1 to 60 switches the pot on for this income; null or 0 switches it off. */
    @PutMapping("/income/{id}")
    public TaxView share(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody ShareBody b) {
        return service.setShare(CurrentMember.from(jwt), id, new ShareEdit(b.pct(), b.since()));
    }

    @PostMapping("/payments")
    public TaxView pay(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PaymentBody b) {
        return service.addPayment(CurrentMember.from(jwt), new NewPayment(b.amount(), b.paidOn(), b.note()));
    }

    @DeleteMapping("/payments/{id}")
    public TaxView unpay(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.removePayment(CurrentMember.from(jwt), id);
    }

    @PutMapping("/settings")
    public TaxView settings(@AuthenticationPrincipal Jwt jwt, @RequestBody SettingsBody b) {
        return service.settings(CurrentMember.from(jwt), new SettingsEdit(b.keptApart(), b.ownDueOn()));
    }
}
