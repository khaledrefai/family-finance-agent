package ae.familyfinance.core.lessons;

import ae.familyfinance.core.audit.AgentRunFilter;
import ae.familyfinance.core.auth.CurrentMember;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * The camel's money lessons for kids.
 * <ul>
 *   <li>{@code GET /api/lessons}: a child's lessons and which are finished.</li>
 *   <li>{@code POST /api/lessons/{key}/answer}: a child answers the lesson's question; the first right answer gives stars.</li>
 *   <li>{@code GET /api/lessons/family}: for a parent, each child's finished lessons.</li>
 * </ul>
 * Only a child's own tap answers a lesson: calls made by an agent run are refused, so no agent can earn a kid stars.
 */
@RestController
@RequestMapping("/api/lessons")
public class LessonController {

    public record NewAnswer(@NotNull Integer choice) {
    }

    private final LessonService service;

    public LessonController(LessonService service) {
        this.service = service;
    }

    @GetMapping
    public LessonService.Lessons mine(@AuthenticationPrincipal Jwt jwt) {
        return service.forChild(CurrentMember.from(jwt));
    }

    @PostMapping("/{key}/answer")
    public LessonService.Answer answer(@AuthenticationPrincipal Jwt jwt, @PathVariable String key,
                                       @Valid @RequestBody NewAnswer a, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "Only a child can answer a lesson, in the app");
        return service.answer(CurrentMember.from(jwt), key, a.choice());
    }

    @GetMapping("/family")
    public List<LessonService.KidLessons> family(@AuthenticationPrincipal Jwt jwt) {
        return service.forFamily(CurrentMember.from(jwt));
    }
}
