package ae.familyfinance.core.oauth;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.auth.TokenService;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.family.AgeBand;
import ae.familyfinance.core.family.Member;
import ae.familyfinance.core.family.MemberRepository;
import ae.familyfinance.core.family.Role;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Connecting Claude or ChatGPT (OAuth 2.1, authorization code + PKCE S256, dynamic client registration, rotating
 * refresh tokens). The member signs in on the app's own /connect page and the assistant gets a short-lived token for
 * that member, so every call goes through the same roles and checks as the app. Passwords never reach the assistant.
 */
@Service
public class OAuthService {

    static final Duration ACCESS_TTL = Duration.ofHours(1);
    static final Duration CODE_TTL = Duration.ofMinutes(5);
    static final Duration IDLE_LIMIT = Duration.ofDays(60);   // a connection unused this long has to sign in again

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient db;
    private final MemberRepository members;
    private final TokenService tokens;

    public OAuthService(JdbcClient db, MemberRepository members, TokenService tokens) {
        this.db = db;
        this.members = members;
        this.tokens = tokens;
    }

    /** An OAuth error for the token and registration endpoints: {@code error} and {@code error_description}. */
    public static class OAuthError extends RuntimeException {
        final String error;
        final HttpStatus status;

        OAuthError(String error, String description) {
            this(HttpStatus.BAD_REQUEST, error, description);
        }

        OAuthError(HttpStatus status, String error, String description) {
            super(description);
            this.error = error;
            this.status = status;
        }
    }

    public record Registered(String clientId, String clientSecret, String clientName, List<String> redirectUris) {
    }

    public record ClientInfo(String clientId, String clientName) {
    }

    public record Tokens(String accessToken, String refreshToken, long expiresIn) {
    }

    public record Connection(UUID id, String app, UUID memberId, String memberName, OffsetDateTime connectedAt,
                             OffsetDateTime lastUsedAt) {
    }

    // ------------------------------------------------------------------ registration (RFC 7591)

    @Transactional
    public Registered register(String clientName, List<String> redirectUris, String authMethod) {
        if (redirectUris == null || redirectUris.isEmpty() || redirectUris.size() > 5) {
            throw new OAuthError("invalid_redirect_uri", "Give one to five redirect_uris");
        }
        for (String uri : redirectUris) {
            if (!allowedRedirect(uri)) {
                throw new OAuthError("invalid_redirect_uri", "A redirect_uri must be https (or http on localhost)");
            }
        }
        String name = clientName == null || clientName.isBlank() ? "An AI assistant" : clientName.strip();
        if (name.length() > 100) name = name.substring(0, 100);
        String clientId = "ffc_" + random(18);
        boolean wantsSecret = authMethod != null && !"none".equals(authMethod);
        String secret = wantsSecret ? random(32) : null;
        db.sql("INSERT INTO oauth_client (client_id, client_name, redirect_uris, client_secret_hash) VALUES (?, ?, ?, ?)")
                .params(clientId, name, redirectUris.toArray(String[]::new), secret == null ? null : sha256(secret))
                .update();
        return new Registered(clientId, secret, name, redirectUris);
    }

    static boolean allowedRedirect(String uri) {
        try {
            URI u = URI.create(uri);
            if (u.getFragment() != null || u.getHost() == null) return false;
            if ("https".equals(u.getScheme())) return true;
            return "http".equals(u.getScheme())
                    && ("localhost".equals(u.getHost()) || "127.0.0.1".equals(u.getHost()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ the /connect page

    /** The assistant's name for the connect page, once its redirect address checks out. */
    public ClientInfo client(String clientId, String redirectUri) {
        return new ClientInfo(clientId, checkedClient(clientId, redirectUri));
    }

    private String checkedClient(String clientId, String redirectUri) {
        Map<String, Object> row = db.sql("SELECT client_name, redirect_uris FROM oauth_client WHERE client_id = ?")
                .param(clientId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                        "This connection link isn't valid. Start again from Claude or ChatGPT"));
        if (!redirects(row).contains(redirectUri)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "This connection link isn't valid. Start again from Claude or ChatGPT");
        }
        return (String) row.get("client_name");
    }

    private static List<String> redirects(Map<String, Object> row) {
        try {
            return List.of((String[]) ((java.sql.Array) row.get("redirect_uris")).getArray());
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The signed-in member said yes on /connect: a one-time code for the assistant, returned as the address to go
     * back to. Kids under 13 are sent to the app; teens can't connect Claude (18 and over).
     */
    @Transactional
    public String approve(CurrentMember me, String clientId, String redirectUri, String codeChallenge,
                          String challengeMethod, String state, String issuer) {
        String clientName = checkedClient(clientId, redirectUri);
        if (codeChallenge == null || !codeChallenge.matches("[A-Za-z0-9_-]{43,128}") || !"S256".equals(challengeMethod)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "This connection link is missing its PKCE check. Start again from Claude or ChatGPT");
        }
        Member member = members.findById(me.memberId()).orElseThrow();
        checkAge(member, clientName);
        String code = random(32);
        db.sql("""
                INSERT INTO oauth_code (code_hash, client_id, member_id, redirect_uri, code_challenge, expires_at)
                VALUES (?, ?, ?, ?, ?, ?)""")
                .params(sha256(code), clientId, member.getId(), redirectUri, codeChallenge,
                        OffsetDateTime.now().plus(CODE_TTL))
                .update();
        String sep = redirectUri.contains("?") ? "&" : "?";
        // iss (RFC 9207) lets the assistant check the code came from this app and not a look-alike
        return redirectUri + sep + "code=" + enc(code) + (state == null ? "" : "&state=" + enc(state)) + "&iss=" + enc(issuer);
    }

    static void checkAge(Member member, String clientName) {
        if (member.getRole() != Role.CHILD) return;
        if (member.getAgeBand() != AgeBand.TEEN_13_17) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "Claude and ChatGPT are not for under-13s. Use the Family Finance Coach app to ask for things and log spending");
        }
        if (clientName.toLowerCase(Locale.ROOT).contains("claude")) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "Claude is only for people aged 18 and over. Use the Family Finance Coach app, or ChatGPT with a parent's permission");
        }
    }

    // ------------------------------------------------------------------ the token endpoint

    @Transactional
    public Tokens exchangeCode(String clientId, String clientSecret, String code, String redirectUri, String verifier) {
        checkClientSecret(clientId, clientSecret);
        if (code == null || verifier == null) throw new OAuthError("invalid_request", "code and code_verifier are needed");
        Map<String, Object> row = db.sql("""
                UPDATE oauth_code SET used = true
                 WHERE code_hash = ? AND used = false RETURNING client_id, member_id, redirect_uri, code_challenge, expires_at < now() AS expired""")
                .param(sha256(code)).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new OAuthError("invalid_grant", "This code is not valid or was already used"));
        if (!clientId.equals(row.get("client_id")) || !String.valueOf(redirectUri).equals(row.get("redirect_uri"))) {
            throw new OAuthError("invalid_grant", "This code was given to another app or address");
        }
        if (Boolean.TRUE.equals(row.get("expired"))) {
            throw new OAuthError("invalid_grant", "This code has expired");
        }
        if (!pkceMatches(verifier, (String) row.get("code_challenge"))) {
            throw new OAuthError("invalid_grant", "The PKCE check did not match");
        }
        Member member = members.findById((UUID) row.get("member_id")).filter(Member::isActive)
                .orElseThrow(() -> new OAuthError("invalid_grant", "This login is no longer active"));
        String refresh = random(32);
        UUID grantId = db.sql("""
                INSERT INTO oauth_grant (client_id, member_id, family_id, refresh_hash) VALUES (?, ?, ?, ?) RETURNING id""")
                .params(clientId, member.getId(), member.getFamilyId(), sha256(refresh)).query(UUID.class).single();
        return new Tokens(access(member, grantId, clientId), refresh, ACCESS_TTL.toSeconds());
    }

    @Transactional
    public Tokens refresh(String clientId, String clientSecret, String refreshToken) {
        checkClientSecret(clientId, clientSecret);
        if (refreshToken == null) throw new OAuthError("invalid_request", "refresh_token is needed");
        String next = random(32);
        // Rotation: the old refresh token stops working the moment a new one is handed out
        Map<String, Object> row = db.sql("""
                UPDATE oauth_grant SET refresh_hash = ?, last_used_at = now()
                 WHERE refresh_hash = ? AND client_id = ? AND revoked_at IS NULL AND last_used_at > ?
                 RETURNING id, member_id""")
                .params(sha256(next), sha256(refreshToken), clientId, OffsetDateTime.now().minus(IDLE_LIMIT))
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new OAuthError("invalid_grant", "Please connect again"));
        Member member = members.findById((UUID) row.get("member_id")).filter(Member::isActive)
                .orElseThrow(() -> new OAuthError("invalid_grant", "This login is no longer active"));
        return new Tokens(access(member, (UUID) row.get("id"), clientId), next, ACCESS_TTL.toSeconds());
    }

    private String access(Member member, UUID grantId, String clientId) {
        return tokens.issue(member, ACCESS_TTL, Map.of(TokenService.CLAIM_GRANT, grantId.toString(), "cid", clientId));
    }

    private void checkClientSecret(String clientId, String clientSecret) {
        if (clientId == null) throw new OAuthError(HttpStatus.UNAUTHORIZED, "invalid_client", "client_id is needed");
        Optional<String> hash = db.sql("SELECT coalesce(client_secret_hash, '') FROM oauth_client WHERE client_id = ?")
                .param(clientId).query(String.class).optional();
        if (hash.isEmpty()) throw new OAuthError(HttpStatus.UNAUTHORIZED, "invalid_client", "Unknown client");
        if (!hash.get().isEmpty() && (clientSecret == null || !MessageDigest.isEqual(
                hash.get().getBytes(StandardCharsets.UTF_8), sha256(clientSecret).getBytes(StandardCharsets.UTF_8)))) {
            throw new OAuthError(HttpStatus.UNAUTHORIZED, "invalid_client", "The client secret is wrong");
        }
    }

    static boolean pkceMatches(String verifier, String challenge) {
        if (!verifier.matches("[A-Za-z0-9._~-]{43,128}")) return false;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            String computed = Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
            return MessageDigest.isEqual(computed.getBytes(StandardCharsets.US_ASCII), challenge.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ connected apps (Family settings)

    /** A parent sees every connection in the family; a child only their own. */
    public List<Connection> connections(CurrentMember me) {
        return db.sql("""
                SELECT g.id, c.client_name, g.member_id, m.display_name, g.created_at, g.last_used_at
                  FROM oauth_grant g JOIN oauth_client c ON c.client_id = g.client_id JOIN member m ON m.id = g.member_id
                 WHERE g.family_id = ? AND g.revoked_at IS NULL AND (? OR g.member_id = ?)
                 ORDER BY g.created_at DESC""")
                .params(me.familyId(), me.isParent(), me.memberId())
                .query((rs, i) -> new Connection(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                        rs.getString(4), rs.getObject(5, OffsetDateTime.class), rs.getObject(6, OffsetDateTime.class)))
                .list();
    }

    @Transactional
    public void disconnect(CurrentMember me, UUID id) {
        int n = db.sql("""
                UPDATE oauth_grant SET revoked_at = now()
                 WHERE id = ? AND family_id = ? AND revoked_at IS NULL AND (? OR member_id = ?)""")
                .params(id, me.familyId(), me.isParent(), me.memberId()).update();
        if (n == 0) throw new ApiException(HttpStatus.NOT_FOUND, "That connection isn't here any more");
    }

    /** For every request with a connected assistant's token: is its connection still on? */
    public boolean active(UUID grantId) {
        return db.sql("SELECT count(*) FROM oauth_grant WHERE id = ? AND revoked_at IS NULL")
                .param(grantId).query(Long.class).single() > 0;
    }

    // ------------------------------------------------------------------ helpers

    private static String random(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
