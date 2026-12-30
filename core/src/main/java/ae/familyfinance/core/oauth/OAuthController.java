package ae.familyfinance.core.oauth;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.oauth.OAuthService.Connection;
import ae.familyfinance.core.oauth.OAuthService.OAuthError;
import ae.familyfinance.core.oauth.OAuthService.Registered;
import ae.familyfinance.core.oauth.OAuthService.Tokens;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The sign-in for Claude and ChatGPT (see {@link OAuthService}). Public: the metadata, registration and token
 * endpoints. Signed in: approving on the /connect page and the family's list of connected apps.
 */
@RestController
public class OAuthController {

    private final OAuthService service;
    private final String publicUrl;

    public OAuthController(OAuthService service,
                           @Value("${app.oauth.public-url:https://www.family-finance-coach.com}") String publicUrl) {
        this.service = service;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    /** RFC 8414 authorization server metadata (also answered at the OpenID address some clients try first). */
    @GetMapping({"/.well-known/oauth-authorization-server", "/.well-known/openid-configuration",
            "/api/oauth/metadata"})
    public ResponseEntity<Map<String, Object>> metadata() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("issuer", publicUrl);
        m.put("authorization_endpoint", publicUrl + "/connect");
        m.put("token_endpoint", publicUrl + "/api/oauth/token");
        m.put("registration_endpoint", publicUrl + "/api/oauth/register");
        m.put("response_types_supported", List.of("code"));
        m.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
        m.put("code_challenge_methods_supported", List.of("S256"));
        m.put("token_endpoint_auth_methods_supported", List.of("none", "client_secret_post", "client_secret_basic"));
        m.put("scopes_supported", List.of("family"));
        m.put("authorization_response_iss_parameter_supported", true);
        m.put("service_documentation", publicUrl);
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(m);
    }

    public record RegisterBody(@JsonProperty("client_name") String clientName,
                               @JsonProperty("redirect_uris") List<String> redirectUris,
                               @JsonProperty("token_endpoint_auth_method") String tokenEndpointAuthMethod) {
    }

    /** RFC 7591 dynamic client registration: how Claude and ChatGPT introduce themselves. */
    @PostMapping(value = "/api/oauth/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> register(@RequestBody RegisterBody body) {
        Registered r = service.register(body.clientName(), body.redirectUris(), body.tokenEndpointAuthMethod());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("client_id", r.clientId());
        out.put("client_id_issued_at", System.currentTimeMillis() / 1000);
        out.put("client_name", r.clientName());
        out.put("redirect_uris", r.redirectUris());
        out.put("grant_types", List.of("authorization_code", "refresh_token"));
        out.put("response_types", List.of("code"));
        if (r.clientSecret() != null) {
            out.put("client_secret", r.clientSecret());
            out.put("client_secret_expires_at", 0);
            out.put("token_endpoint_auth_method",
                    "client_secret_basic".equals(body.tokenEndpointAuthMethod()) ? "client_secret_basic" : "client_secret_post");
        } else {
            out.put("token_endpoint_auth_method", "none");
        }
        out.put("scope", "family");
        return out;
    }

    /** For the /connect page: which assistant is asking (only once its return address checks out). */
    @GetMapping("/api/oauth/client")
    public OAuthService.ClientInfo client(@RequestParam("client_id") String clientId,
                                          @RequestParam("redirect_uri") String redirectUri) {
        return service.client(clientId, redirectUri);
    }

    public record ApproveBody(@NotBlank @Size(max = 64) String clientId, @NotBlank @Size(max = 2000) String redirectUri,
                              @Size(max = 128) String codeChallenge, @Size(max = 10) String codeChallengeMethod,
                              @Size(max = 1000) String state) {
    }

    public record ApproveResult(String redirect) {
    }

    /** The signed-in member pressed Allow on /connect. */
    @PostMapping("/api/oauth/authorize")
    public ApproveResult approve(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ApproveBody b) {
        CurrentMember me = CurrentMember.from(jwt);
        if (jwt.getClaimAsString("gid") != null) {
            throw new OAuthError(HttpStatus.FORBIDDEN, "access_denied", "An assistant can't connect another assistant");
        }
        return new ApproveResult(service.approve(me, b.clientId(), b.redirectUri(), b.codeChallenge(),
                b.codeChallengeMethod(), b.state(), publicUrl));
    }

    /** The token endpoint (form-encoded, as OAuth asks). */
    @PostMapping(value = "/api/oauth/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Map<String, Object>> token(@RequestParam MultiValueMap<String, String> form,
                                                     @RequestHeader(value = "Authorization", required = false) String auth) {
        String clientId = form.getFirst("client_id");
        String secret = form.getFirst("client_secret");
        if (auth != null && auth.startsWith("Basic ")) {
            String[] pair = new String(Base64.getDecoder().decode(auth.substring(6).trim()), StandardCharsets.UTF_8)
                    .split(":", 2);
            clientId = java.net.URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
            secret = pair.length > 1 ? java.net.URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : null;
        }
        Tokens t = switch (String.valueOf(form.getFirst("grant_type"))) {
            case "authorization_code" -> service.exchangeCode(clientId, secret, form.getFirst("code"),
                    form.getFirst("redirect_uri"), form.getFirst("code_verifier"));
            case "refresh_token" -> service.refresh(clientId, secret, form.getFirst("refresh_token"));
            default -> throw new OAuthError("unsupported_grant_type", "Use authorization_code or refresh_token");
        };
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("access_token", t.accessToken());
        out.put("token_type", "Bearer");
        out.put("expires_in", t.expiresIn());
        out.put("refresh_token", t.refreshToken());
        out.put("scope", "family");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(out);
    }

    @GetMapping("/api/oauth/connections")
    public List<Connection> connections(@AuthenticationPrincipal Jwt jwt) {
        return service.connections(CurrentMember.from(jwt));
    }

    @DeleteMapping("/api/oauth/connections/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disconnect(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.disconnect(CurrentMember.from(jwt), id);
    }

    @ExceptionHandler(OAuthError.class)
    ResponseEntity<Map<String, String>> oauthError(OAuthError e) {
        return ResponseEntity.status(e.status).cacheControl(CacheControl.noStore())
                .body(Map.of("error", e.error, "error_description", e.getMessage()));
    }
}
