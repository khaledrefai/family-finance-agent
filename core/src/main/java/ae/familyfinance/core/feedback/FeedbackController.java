package ae.familyfinance.core.feedback;

import ae.familyfinance.core.audit.AgentRunFilter;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

/**
 * In-app feedback and the parents' short "would you pay?" interview.
 * <ul>
 *   <li>{@code POST /api/feedback}: a quick rating (+ optional comment) from anyone, parent or kid.</li>
 *   <li>{@code GET/PUT /api/feedback/interview}: a parent's own interview answers (one set per parent).</li>
 *   <li>{@code GET /api/feedback/results} and {@code /export.csv}: the totals and raw answers, only for the usernames in
 *       FEEDBACK_ADMINS (the app owner). The demo family is always left out.</li>
 * </ul>
 * Only a person's own tap saves anything here: calls made by an agent run are refused.
 */
@RestController
@RequestMapping("/api/feedback")
public class FeedbackController {

    public record NewFeedback(@NotNull @Min(1) @Max(5) Integer rating,
                              @Size(max = 30) @Pattern(regexp = "[A-Z_]*") String liked,
                              @Size(max = 1000) String comment,
                              @Size(max = 60) String screen) {
    }

    public record Interview(
            @NotNull @Pattern(regexp = "BANK_APP|SPREADSHEET|OTHER_APP|NOTEBOOK|IN_MY_HEAD|NOT_REALLY") String trackToday,
            @Size(max = 500) String hardestPart,
            @NotNull @Pattern(regexp = "KIDS_ASK|FREE_UNTIL_PAYDAY|RECEIPTS|PRICE_COMPARE|DINNERS|SUMMARY|GOALS|NOTHING_YET")
            String mostUseful,
            @NotNull @Pattern(regexp = "YES|MAYBE|NO") String wouldPay,
            @NotNull Integer maxMonthlyAed,
            @Size(max = 500) String worthPayingFor,
            @NotNull @Min(0) @Max(10) Integer recommend,
            boolean followUpOk) {
    }

    private final FeedbackService service;

    public FeedbackController(FeedbackService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)   // no body: the app only needs to know it was saved
    public void give(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NewFeedback f, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "Only a person can give feedback, in the app");
        service.give(CurrentMember.from(jwt), f);
    }

    /** The parent's own answers, or 204 if they have not done the interview yet. */
    @GetMapping("/interview")
    public ResponseEntity<Interview> mine(@AuthenticationPrincipal Jwt jwt) {
        CurrentMember me = parent(jwt);
        Optional<Interview> answers = service.interviewOf(me);
        return answers.map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PutMapping("/interview")
    public Interview answer(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Interview answers,
                            HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "Only a parent can answer the questions, in the app");
        CurrentMember me = parent(jwt);
        if (!FeedbackService.PRICES.contains(answers.maxMonthlyAed())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Pick one of the prices shown");
        }
        service.saveInterview(me, answers);
        return answers;
    }

    @GetMapping("/results")
    public FeedbackService.Results results(@AuthenticationPrincipal Jwt jwt, HttpServletRequest http) {
        admin(jwt, http);
        return service.results();
    }

    /** {@code what=interviews} (default), {@code feedback} (real families' rows) or {@code demo} (demo testers). */
    @GetMapping(value = "/export.csv", produces = "text/csv")
    public ResponseEntity<String> export(@AuthenticationPrincipal Jwt jwt, HttpServletRequest http,
                                         @RequestParam(defaultValue = "interviews") String what) {
        admin(jwt, http);
        String name = switch (what) {
            case "feedback" -> "feedback";
            case "demo" -> "demo-testers";
            default -> "interviews";
        };
        String csv = switch (name) {
            case "feedback" -> service.feedbackCsv();
            case "demo-testers" -> service.demoTestersCsv();
            default -> service.interviewsCsv();
        };
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + ".csv\"")
                .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .body(csv);
    }

    private static CurrentMember parent(Jwt jwt) {
        CurrentMember me = CurrentMember.from(jwt);
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "These questions are for parents");
        }
        return me;
    }

    private void admin(Jwt jwt, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "Only the app owner can see the feedback results");
        if (!service.isAdmin(CurrentMember.from(jwt))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only the app owner can see the feedback results");
        }
    }
}
