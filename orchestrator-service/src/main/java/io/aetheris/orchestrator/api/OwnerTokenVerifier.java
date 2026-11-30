package io.aetheris.orchestrator.api;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Independently verifies a Platform Identity access token on the runtime,
 * whether or not the request came through the Platform Gateway (issue #23,
 * practical scope). Mirrors the Platform services' HS256 contract: exact
 * issuer, single exact audience, bounded lifetime, positive integral
 * {@code uid}, string scopes. Identity headers are never consulted.
 *
 * Without a configured secret the verifier is disabled and every protected
 * request is denied. Known gaps (documented): no tenant/project binding, no
 * live session revocation check (a revoked session keeps access until its
 * JWT expires, at most one hour) and no RS256 mode yet (fails closed).
 */
@Component
public class OwnerTokenVerifier {
    static final long MAX_ACCESS_TOKEN_LIFETIME_SECONDS = 3600;
    private static final int MIN_SECRET_BYTES = 32;
    private static final Pattern PLACEHOLDER = Pattern.compile("(?i)(change-me|test-only|ci-secret|example|placeholder)");

    /** A verified account and the scopes signed into its token. */
    public record VerifiedOwner(long uid, Set<String> scopes) {
    }

    private final SecretKey key;
    private final String issuer;
    private final String audience;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public OwnerTokenVerifier(@Value("${aetheris.jwt.secret:}") String secret,
                              @Value("${aetheris.jwt.issuer:aetheris-identity}") String issuer,
                              @Value("${aetheris.jwt.audience:aetheris-api}") String audience) {
        this(secret, issuer, audience, Clock.systemUTC());
    }

    OwnerTokenVerifier(String secret, String issuer, String audience, Clock clock) {
        if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()) {
            throw new IllegalStateException("JWT issuer and audience must be configured");
        }
        this.issuer = issuer;
        this.audience = audience;
        this.clock = clock;
        if (secret == null || secret.isBlank()) {
            this.key = null;
            return;
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_SECRET_BYTES || PLACEHOLDER.matcher(secret).find()) {
            throw new IllegalStateException("aetheris.jwt.secret is too short or a known placeholder");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
    }

    public boolean enabled() {
        return key != null;
    }

    public Optional<VerifiedOwner> verify(String compactToken) {
        if (key == null || compactToken == null || compactToken.isBlank()) {
            return Optional.empty();
        }
        try {
            Instant now = clock.instant();
            Jws<Claims> signed = Jwts.parser()
                .verifyWith(key)
                .clock(() -> Date.from(now))
                .requireIssuer(issuer)
                .requireAudience(audience)
                .build()
                .parseSignedClaims(compactToken);
            Claims claims = signed.getPayload();
            if (!Set.of(audience).equals(claims.getAudience())) {
                return Optional.empty();
            }
            Date expires = claims.getExpiration();
            Date issued = claims.getIssuedAt();
            if (expires == null || issued == null
                || !expires.toInstant().isAfter(issued.toInstant())
                || Duration.between(issued.toInstant(), expires.toInstant())
                       .compareTo(Duration.ofSeconds(MAX_ACCESS_TOKEN_LIFETIME_SECONDS)) > 0
                || !expires.toInstant().isAfter(now)
                || issued.toInstant().isAfter(now.plusSeconds(30))
                || claims.getSubject() == null || claims.getSubject().isBlank()) {
                return Optional.empty();
            }
            Object uid = claims.get("uid");
            long verifiedUid;
            if (uid instanceof Integer value) {
                verifiedUid = value.longValue();
            } else if (uid instanceof Long value) {
                verifiedUid = value;
            } else {
                return Optional.empty(); // rejects 42.5, strings, absent
            }
            if (verifiedUid <= 0) {
                return Optional.empty();
            }
            if (!(claims.get("scopes") instanceof Collection<?> raw)
                || !raw.stream().allMatch(String.class::isInstance)) {
                return Optional.empty();
            }
            Set<String> scopes = raw.stream().map(String.class::cast)
                .map(s -> s.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
            return Optional.of(new VerifiedOwner(verifiedUid, scopes));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }
}
