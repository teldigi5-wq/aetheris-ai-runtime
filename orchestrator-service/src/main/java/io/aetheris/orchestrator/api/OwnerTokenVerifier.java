package io.aetheris.orchestrator.api;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.aetheris.orchestrator.security.JwtParserHardening;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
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
 * practical scope). Mirrors the Platform services' verifier
 * (DirectApiJwtFilter): exact issuer, single exact audience, lifetime of at most
 * one hour, positive integral {@code uid}, string scopes. Identity headers are
 * never consulted.
 *
 * Modes (same settings and environment names as the Platform services):
 * <ul>
 *   <li>{@code hmac} (default): {@code aetheris.jwt.secret}, at least 32 bytes and
 *   not a placeholder. Without a secret the verifier is disabled and every
 *   protected request is denied.</li>
 *   <li>{@code rs256}: pinned RSA public key(s) only, never fetched by kid; RSA
 *   keys of at least 3072 bits; strict kid; the signed kid must match the key
 *   that verified; an optional previous key with a hard UTC cutoff at most one
 *   hour ahead.</li>
 * </ul>
 * Mixed or invalid configuration fails startup. Known gaps (documented): no
 * tenant/project binding and no live session revocation check.
 */
@Component
public class OwnerTokenVerifier {
    static final long MAX_ACCESS_TOKEN_LIFETIME_SECONDS = 3600;
    static final long MAX_PREVIOUS_KEY_GRACE_SECONDS = 3600;
    private static final int MIN_SECRET_BYTES = 32;
    private static final int MIN_RSA_BITS = 3072;
    private static final int MAX_KEY_TEXT = 16384;
    private static final Pattern KID = Pattern.compile("[a-z][a-z0-9-]{0,30}");
    private static final Pattern PLACEHOLDER = Pattern.compile("(?i)(change-me|test-only|ci-secret|example|placeholder)");

    /** A verified account and the scopes signed into its token. */
    public record VerifiedOwner(long uid, Set<String> scopes, Long organization, String organizationRole,
                                long issuedAt) {
        // Test convenience: unknown issue time (0) is never earlier than a cutoff.
        public VerifiedOwner(long uid, Set<String> scopes) {
            this(uid, scopes, null, null, 0L);
        }

        public VerifiedOwner(long uid, Set<String> scopes, Long organization, String organizationRole) {
            this(uid, scopes, organization, organizationRole, 0L);
        }
    }

    private static final Set<String> ORG_ROLES = Set.of("OWNER", "ADMIN", "MEMBER");

    private final String mode;
    private final SecretKey hmacKey;
    private final PublicKey rsaKey;
    private final String rsaKid;
    private final PublicKey previousRsaKey;
    private final String previousRsaKid;
    private final Instant previousKeyNotAfter;
    private final String issuer;
    private final String audience;
    private final Clock clock;

    @Autowired
    public OwnerTokenVerifier(@Value("${aetheris.jwt.secret:}") String secret,
                              @Value("${aetheris.jwt.issuer:aetheris-identity}") String issuer,
                              @Value("${aetheris.jwt.audience:aetheris-api}") String audience,
                              @Value("${aetheris.jwt.mode:hmac}") String mode,
                              @Value("${aetheris.jwt.rsa-public-key-x509-base64:${AETHERIS_JWT_RSA_PUBLIC_KEY_X509_B64:}}") String publicKey,
                              @Value("${aetheris.jwt.kid:}") String kid,
                              @Value("${aetheris.jwt.rsa-previous-public-key-x509-base64:${AETHERIS_JWT_RSA_PREVIOUS_PUBLIC_KEY_X509_B64:}}") String previousPublicKey,
                              @Value("${aetheris.jwt.previous-kid:}") String previousKid,
                              @Value("${aetheris.jwt.previous-key-not-after-epoch-seconds:}") String previousNotAfter) {
        this(secret, issuer, audience, mode, publicKey, kid, previousPublicKey, previousKid, previousNotAfter,
            Clock.systemUTC());
    }

    /** HMAC convenience used by tests. */
    OwnerTokenVerifier(String secret, String issuer, String audience, Clock clock) {
        this(secret, issuer, audience, "hmac", "", "", "", "", "", clock);
    }

    OwnerTokenVerifier(String secret, String issuer, String audience, String mode, String publicKey, String kid,
                       String previousPublicKey, String previousKid, String previousNotAfter, Clock clock) {
        if (isBlank(issuer) || isBlank(audience)) {
            throw new IllegalStateException("JWT issuer and audience must be configured");
        }
        this.issuer = issuer;
        this.audience = audience;
        this.clock = clock;
        this.mode = isBlank(mode) ? "hmac" : mode.trim().toLowerCase(Locale.ROOT);
        if ("hmac".equals(this.mode)) {
            if (!isBlank(publicKey) || !isBlank(kid) || !isBlank(previousPublicKey)
                || !isBlank(previousKid) || !isBlank(previousNotAfter)) {
                throw new IllegalStateException("RSA settings are not allowed in hmac mode");
            }
            this.rsaKey = null;
            this.rsaKid = null;
            this.previousRsaKey = null;
            this.previousRsaKid = null;
            this.previousKeyNotAfter = null;
            if (isBlank(secret)) {
                this.hmacKey = null; // disabled: every protected request is denied
                return;
            }
            byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
            if (bytes.length < MIN_SECRET_BYTES || PLACEHOLDER.matcher(secret).find()) {
                throw new IllegalStateException("aetheris.jwt.secret is too short or a known placeholder");
            }
            this.hmacKey = Keys.hmacShaKeyFor(bytes);
        } else if ("rs256".equals(this.mode)) {
            if (!isBlank(secret) || isBlank(publicKey) || isBlank(kid) || !KID.matcher(kid).matches()
                || isBlank(previousPublicKey) != isBlank(previousKid)) {
                throw new IllegalStateException("Invalid RS256 JWT verifier configuration");
            }
            this.hmacKey = null;
            this.rsaKey = rsa(publicKey);
            this.rsaKid = kid;
            if (!isBlank(previousKid)) {
                if (!KID.matcher(previousKid).matches() || previousKid.equals(kid)) {
                    throw new IllegalStateException("Invalid RS256 previous-key configuration");
                }
                PublicKey previous = rsa(previousPublicKey);
                if (Arrays.equals(previous.getEncoded(), rsaKey.getEncoded())) {
                    throw new IllegalStateException("Previous RSA key duplicates the current key");
                }
                if (isBlank(previousNotAfter) || !previousNotAfter.matches("[1-9][0-9]{9}")) {
                    throw new IllegalStateException("Previous public key requires a strict UTC epoch cutoff");
                }
                Instant cutoff = Instant.ofEpochSecond(Long.parseLong(previousNotAfter));
                if (cutoff.isAfter(clock.instant().plusSeconds(MAX_PREVIOUS_KEY_GRACE_SECONDS))) {
                    throw new IllegalStateException("Previous public key trust exceeds maximum overlap");
                }
                this.previousRsaKey = previous;
                this.previousRsaKid = previousKid;
                this.previousKeyNotAfter = cutoff;
            } else {
                if (!isBlank(previousNotAfter)) {
                    throw new IllegalStateException("Cutoff without previous public key");
                }
                this.previousRsaKey = null;
                this.previousRsaKid = null;
                this.previousKeyNotAfter = null;
            }
        } else {
            throw new IllegalStateException("Unsupported JWT verification mode");
        }
    }

    public boolean enabled() {
        return hmacKey != null || rsaKey != null;
    }

    public Optional<VerifiedOwner> verify(String compactToken) {
        if (!enabled() || compactToken == null || compactToken.isBlank()
                || !JwtParserHardening.isCompactJws(compactToken)) {
            return Optional.empty();
        }
        try {
            Instant now = clock.instant();
            Jws<Claims> signed;
            if (hmacKey != null) {
                signed = parse(compactToken, now, hmacKey);
            } else {
                // Only pinned keys; never select or fetch a key by the token's kid.
                boolean previous = false;
                try {
                    signed = parse(compactToken, now, rsaKey);
                } catch (JwtException notCurrent) {
                    if (previousRsaKey == null || !now.isBefore(previousKeyNotAfter)) {
                        return Optional.empty();
                    }
                    signed = parse(compactToken, now, previousRsaKey);
                    previous = true;
                }
                String expectedKid = previous ? previousRsaKid : rsaKid;
                if (!"RS256".equals(signed.getHeader().getAlgorithm())
                    || !expectedKid.equals(signed.getHeader().getKeyId())) {
                    return Optional.empty();
                }
            }
            return owner(signed.getPayload(), now);
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    private Jws<Claims> parse(String token, Instant now, java.security.Key key) {
        var builder = Jwts.parser().clock(() -> Date.from(now)).requireIssuer(issuer).requireAudience(audience);
        if (key instanceof SecretKey secretKey) {
            builder.verifyWith(secretKey);
        } else {
            builder.verifyWith((PublicKey) key);
        }
        return JwtParserHardening.refuseCompression(builder).build().parseSignedClaims(token);
    }

    private Optional<VerifiedOwner> owner(Claims claims, Instant now) {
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
        // Optional active organization (tenancy, platform #489): positive integral
        // org plus a known orgRole, or neither. Anything else is rejected.
        Object org = claims.get("org");
        Object orgRole = claims.get("orgRole");
        if (org == null && orgRole == null) {
            return Optional.of(new VerifiedOwner(verifiedUid, scopes, null, null,
                issued.toInstant().getEpochSecond()));
        }
        long organization = org instanceof Integer i ? i.longValue() : org instanceof Long l ? l : -1L;
        if (organization <= 0 || !(orgRole instanceof String role) || !ORG_ROLES.contains(role)) {
            return Optional.empty();
        }
        return Optional.of(new VerifiedOwner(verifiedUid, scopes, organization, role,
            issued.toInstant().getEpochSecond()));
    }

    private static PublicKey rsa(String base64) {
        if (base64.length() > MAX_KEY_TEXT) {
            throw new IllegalStateException("RSA public key text too large");
        }
        try {
            PublicKey key = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64.trim())));
            if (!(key instanceof RSAPublicKey rsa) || rsa.getModulus().bitLength() < MIN_RSA_BITS) {
                throw new IllegalStateException("RSA verification key must be at least 3072 bits");
            }
            return key;
        } catch (IllegalStateException weak) {
            throw weak;
        } catch (Exception invalid) {
            throw new IllegalStateException("Invalid RSA public verification key");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
