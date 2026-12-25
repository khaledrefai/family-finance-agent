package ae.familyfinance.core.feedback;

import ae.familyfinance.core.auth.JwtProperties;
import ae.familyfinance.core.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * The public page /feedback: people who only tried the demo family answer the same seven questions without an
 * account. Their answers are counted apart ("tried the demo"). Spam limits: a hidden field a person never fills,
 * five sets a day from one address and 300 a day in all. The address itself is never stored, only a salted hash.
 */
@RestController
@RequestMapping("/api/public/feedback")
public class PublicFeedbackController {

    public record DemoTesterAnswers(@NotNull @Valid FeedbackController.Interview answers,
                                    @Size(max = 80) String name, @Size(max = 160) String contact,
                                    @Size(max = 200) String website) {   // website: the hidden field, left empty by people
    }

    private final FeedbackService service;
    private final byte[] salt;

    public PublicFeedbackController(FeedbackService service, JwtProperties jwt) {
        this.service = service;
        this.salt = jwt.secret().getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void answer(@Valid @RequestBody DemoTesterAnswers body, HttpServletRequest http) {
        if (body.website() != null && !body.website().isBlank()) {
            return;   // a bot filled the hidden field: say thanks, keep nothing
        }
        if (!FeedbackService.PRICES.contains(body.answers().maxMonthlyAed())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Pick one of the prices shown");
        }
        service.saveDemoTester(body.answers(), body.name(), body.contact(), hash(clientAddress(http)));
    }

    /** The first address in X-Forwarded-For (set by nginx and the web app's forwarding), else the connection's. */
    static String clientAddress(HttpServletRequest http) {
        String forwarded = http.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return http.getRemoteAddr();
    }

    private String hash(String address) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(salt);
            return HexFormat.of().formatHex(sha.digest(address.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
