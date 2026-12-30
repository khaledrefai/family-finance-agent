package ae.familyfinance.core.auth;

import ae.familyfinance.core.family.Member;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

@Service
public class TokenService {

    public static final String CLAIM_FAMILY = "fam";
    public static final String CLAIM_ROLE = "role";

    private final JwtEncoder encoder;
    private final JwtProperties props;

    public TokenService(JwtEncoder encoder, JwtProperties props) {
        this.encoder = encoder;
        this.props = props;
    }

    /** A connected assistant's token: the "gid" claim names its connection, so Disconnect stops it at once. */
    public static final String CLAIM_GRANT = "gid";

    public String issue(Member member) {
        return issue(member, props.ttl(), Map.of());
    }

    public String issue(Member member, Duration ttl, Map<String, String> extra) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder builder = JwtClaimsSet.builder()
                .issuer(props.issuer())
                .issuedAt(now)
                .expiresAt(now.plus(ttl))
                .subject(member.getId().toString())
                .claim(CLAIM_FAMILY, member.getFamilyId().toString())
                .claim(CLAIM_ROLE, member.getRole().name());
        extra.forEach(builder::claim);
        JwtClaimsSet claims = builder.build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    public long ttlSeconds() {
        return props.ttl().toSeconds();
    }
}
