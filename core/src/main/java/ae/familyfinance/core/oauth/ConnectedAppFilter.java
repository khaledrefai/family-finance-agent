package ae.familyfinance.core.oauth;

import ae.familyfinance.core.auth.TokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A connected assistant's token (it carries "gid") works only while its connection is on, and only for what the
 * Claude/ChatGPT tools use. Everything else (passwords, family settings, logins, money boxes, rules) stays app-only.
 * Runs after Spring Security, so the token is already checked.
 */
@Component
public class ConnectedAppFilter extends OncePerRequestFilter {

    private static final String ID = "[0-9a-fA-F-]{36}";

    /** "METHOD path" patterns the assistant tools call (agents/app/mcp_family.py). */
    static final List<Pattern> ALLOWED = List.of(
            "GET /api/me", "GET /api/overview", "GET /api/budgets", "GET /api/plan/cashflow", "GET /api/plan/goals",
            "GET /api/requests", "GET /api/family/members", "GET /api/accounts", "GET /api/summary(/kid)?",
            "GET /api/spend/summary", "GET /api/wallet",
            "POST /api/requests/assess", "POST /api/requests", "POST /api/requests/" + ID + "/(approve|reject)",
            "POST /api/payments", "DELETE /api/payments/" + ID,
            "POST /api/plan/commitments/" + ID + "/paid", "POST /api/spend"
    ).stream().map(Pattern::compile).toList();

    private final OAuthService oauth;

    public ConnectedAppFilter(OAuthService oauth) {
        this.oauth = oauth;
    }

    static boolean allowed(String method, String path) {
        String call = method + " " + path.replaceAll("/+$", "");
        return ALLOWED.stream().anyMatch(p -> p.matcher(call).matches());
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String grant = auth != null && auth.getPrincipal() instanceof Jwt jwt ? jwt.getClaimAsString(TokenService.CLAIM_GRANT) : null;
        if (grant != null) {
            if (!oauth.active(UUID.fromString(grant))) {
                refuse(response, 401, "This connection was switched off. Connect again from Claude or ChatGPT");
                return;
            }
            if (!allowed(request.getMethod(), request.getRequestURI())) {
                refuse(response, 403, "Claude and ChatGPT can't do that. Use the Family Finance Coach app for it");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private static void refuse(HttpServletResponse response, int status, String detail) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("{\"status\":" + status + ",\"detail\":\"" + detail + "\"}");
    }
}
