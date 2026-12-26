package io.aetheris.orchestrator.api;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CVE-2026-142242 (GHSA-j78m-9g88-c867): JJWT through 0.13.0 has no decompression
 * limit and no fixed release. The runtime's owner-token verifier is the direct-port
 * boundary, so a correctly signed token that asks to be compressed, and any
 * five-part encrypted token, must be refused without touching the payload.
 */
class OwnerTokenCompressionHardeningTest {
    private static final String SECRET = randomSecret();
    private static final String ISSUER = "aetheris-identity";
    private static final String AUDIENCE = "aetheris-api";

    private static String randomSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).substring(0, 32);
    }

    private static String token(boolean zip, boolean gzip) {
        Instant now = Instant.now();
        var builder = Jwts.builder().issuer(ISSUER).audience().add(AUDIENCE).and()
            .subject("synthetic-owner@example.invalid").claim("uid", 77L)
            .claim("scopes", List.of("orchestrator:read", "orchestrator:write"))
            .issuedAt(Date.from(now.minusSeconds(60))).expiration(Date.from(now.plusSeconds(600)));
        if (zip) builder.compressWith(Jwts.ZIP.DEF);
        if (gzip) builder.compressWith(Jwts.ZIP.GZIP);
        return builder.signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256).compact();
    }

    private static OwnerTokenVerifier verifier() {
        return new OwnerTokenVerifier(SECRET, ISSUER, AUDIENCE, Clock.systemUTC());
    }

    @Test
    void ordinaryUncompressedTokenStillVerifies() {
        assertTrue(verifier().verify(token(false, false)).isPresent());
    }

    @Test
    void compressedSignedTokensAreRefused() {
        assertFalse(verifier().verify(token(true, false)).isPresent());
        assertFalse(verifier().verify(token(false, true)).isPresent());
    }

    @Test
    void fivePartEncryptedTokenIsRefused() {
        String encrypted = Jwts.builder().subject("synthetic@example.invalid")
            .compressWith(Jwts.ZIP.DEF)
            .encryptWith(Jwts.ENC.A256GCM.key().build(), Jwts.ENC.A256GCM).compact();
        assertFalse(verifier().verify(encrypted).isPresent());
    }
}
