package io.aetheris.orchestrator.security;

import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * CVE-2026-142242 (GHSA-j78m-9g88-c867): JJWT through 0.13.0 decompresses
 * without a limit and has no fixed release. The platform services were hardened
 * in platform #510; this covers the runtime's three pinned RS256 verifiers.
 * Every compressed token below is correctly signed and otherwise valid, so the
 * only reason to refuse it is the compression header. Fixtures are small.
 */
class JwtCompressionHardeningTest {
    private static final String ISS = "https://identity.aetheris.example.invalid";
    private static final String AUD = "aetheris-orchestrator-api";
    private static final String KID = "runtime-ci-key-1";
    private static final String FISS = "https://fence.aetheris.example.invalid";
    private static final String FAUD = "aetheris-runtime-fence-review";
    private static final String FKID = "create-fence-review-key";
    private static final String WISS = "https://workload.aetheris.example.invalid";
    private static final String WAUD = "aetheris-runtime-workload-review";
    private static final String WKID = "create-workload-review-key";

    private static KeyPair identityKey;
    private static KeyPair fenceKey;
    private static KeyPair workloadKey;
    private static RuntimePinnedPrincipalVerifier principals;
    private static RuntimePinnedLocalFenceLeaseVerifier fences;
    private static RuntimePinnedWorkloadIdentityVerifier workloads;

    @BeforeAll
    static void keys() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(3072);
        identityKey = generator.generateKeyPair();
        fenceKey = generator.generateKeyPair();
        workloadKey = generator.generateKeyPair();
        principals = new RuntimePinnedPrincipalVerifier(pem(identityKey), KID, ISS, AUD, Clock.systemUTC());
        fences = new RuntimePinnedLocalFenceLeaseVerifier(pem(fenceKey), FKID, FISS, FAUD, Clock.systemUTC());
        workloads = new RuntimePinnedWorkloadIdentityVerifier(pem(workloadKey), WKID, WISS, WAUD, Clock.systemUTC());
    }

    private static String pem(KeyPair pair) {
        return "-----BEGIN PUBLIC KEY-----\n"
            + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(pair.getPublic().getEncoded())
            + "\n-----END PUBLIC KEY-----";
    }

    private static String principalToken(boolean zip, boolean gzip) {
        Instant now = Instant.now();
        var builder = Jwts.builder().header().keyId(KID).and()
            .subject("alice@my.sliit.lk").issuer(ISS).claim("aud", List.of(AUD))
            .claim("uid", 42).claim("role", "DEVELOPER")
            .claim("scopes", List.of("orchestrator:read", "orchestrator:write"))
            .issuedAt(Date.from(now.minusSeconds(10))).expiration(Date.from(now.plusSeconds(300)));
        if (zip) builder.compressWith(Jwts.ZIP.DEF);
        if (gzip) builder.compressWith(Jwts.ZIP.GZIP);
        return builder.signWith(identityKey.getPrivate(), Jwts.SIG.RS256).compact();
    }

    private static String workloadToken(boolean zip, boolean gzip) {
        Instant now = Instant.now();
        var builder = Jwts.builder().header().keyId(WKID).and()
            .subject("runtime-review-worker-b").issuer(WISS).claim("aud", List.of(WAUD))
            .claim("purpose", "runtime-workload-review").claim("resource", "runtime")
            .issuedAt(Date.from(now.minusSeconds(5))).expiration(Date.from(now.plusSeconds(65)));
        if (zip) builder.compressWith(Jwts.ZIP.DEF);
        if (gzip) builder.compressWith(Jwts.ZIP.GZIP);
        return builder.signWith(workloadKey.getPrivate(), Jwts.SIG.RS256).compact();
    }

    private static String leaseToken(boolean zip, boolean gzip) {
        Instant now = Instant.now();
        var builder = Jwts.builder().header().keyId(FKID).and()
            .subject("synthetic-resource-leader").issuer(FISS).claim("aud", List.of(FAUD))
            .claim("purpose", "runtime-local-fence-review").claim("resource", "runtime")
            .claim("endpoint", "review-primary").claim("term", 7)
            .claim("workload", "runtime-review-worker-b")
            .issuedAt(Date.from(now.minusSeconds(5))).expiration(Date.from(now.plusSeconds(65)));
        if (zip) builder.compressWith(Jwts.ZIP.DEF);
        if (gzip) builder.compressWith(Jwts.ZIP.GZIP);
        return builder.signWith(fenceKey.getPrivate(), Jwts.SIG.RS256).compact();
    }

    @Test
    void ordinaryUncompressedTokensStillVerify() {
        assertDoesNotThrow(() -> principals.verifyBearer("Bearer " + principalToken(false, false)));
        assertDoesNotThrow(() -> workloads.verifySignedWorkload(workloadToken(false, false)));
        assertDoesNotThrow(() -> fences.verifySignedLease(leaseToken(false, false)));
    }

    @Test
    void compressedSignedTokensAreRefusedByEveryPinnedVerifier() {
        for (boolean gzip : new boolean[]{false, true}) {
            boolean zip = !gzip;
            assertThrows(IllegalArgumentException.class,
                () -> principals.verifyBearer("Bearer " + principalToken(zip, gzip)));
            assertThrows(IllegalArgumentException.class,
                () -> workloads.verifySignedWorkload(workloadToken(zip, gzip)));
            assertThrows(IllegalArgumentException.class,
                () -> fences.verifySignedLease(leaseToken(zip, gzip)));
        }
    }

    @Test
    void fivePartEncryptedTokensAreRefusedByEveryPinnedVerifier() {
        String encrypted = Jwts.builder().subject("synthetic@example.invalid")
            .compressWith(Jwts.ZIP.DEF)
            .encryptWith(Jwts.ENC.A256GCM.key().build(), Jwts.ENC.A256GCM).compact();
        assertThrows(IllegalArgumentException.class, () -> principals.verifyBearer("Bearer " + encrypted));
        assertThrows(IllegalArgumentException.class, () -> workloads.verifySignedWorkload(encrypted));
        assertThrows(IllegalArgumentException.class, () -> fences.verifySignedLease(encrypted));
    }
}
