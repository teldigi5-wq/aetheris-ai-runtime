package io.aetheris.orchestrator.api;

import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnerTokenVerifierRs256Test {
    private static final KeyPair CURRENT = OwnerScopedRs256ApiTest.rsa();
    private static final KeyPair PREVIOUS = OwnerScopedRs256ApiTest.rsa();
    private static final String ISS = "aetheris-identity";
    private static final String AUD = "aetheris-api";

    private static String b64(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }

    private static OwnerTokenVerifier rotating(Instant now, Instant cutoff) {
        return new OwnerTokenVerifier("", ISS, AUD, "rs256", b64(CURRENT), "identity-new", b64(PREVIOUS),
            "identity-old", Long.toString(cutoff.getEpochSecond()), Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void previousKeyIsTrustedOnlyBeforeItsCutoffAndOnlyWithItsOwnKid() {
        Instant now = Instant.now();
        String oldToken = OwnerScopedRs256ApiTest.rsToken(PREVIOUS.getPrivate(), "identity-old", 9001L);
        assertEquals(9001L, rotating(now, now.plusSeconds(600)).verify(oldToken).orElseThrow().uid());
        assertTrue(rotating(now, now.minusSeconds(1)).verify(oldToken).isEmpty());
        String swappedKid = OwnerScopedRs256ApiTest.rsToken(PREVIOUS.getPrivate(), "identity-new", 9001L);
        assertTrue(rotating(now, now.plusSeconds(600)).verify(swappedKid).isEmpty());
        String current = OwnerScopedRs256ApiTest.rsToken(CURRENT.getPrivate(), "identity-new", 9002L);
        assertEquals(9002L, rotating(now, now.minusSeconds(1)).verify(current).orElseThrow().uid());
    }

    @Test
    void invalidOrMixedConfigurationFailsStartup() throws Exception {
        Clock clock = Clock.systemUTC();
        String secret = "a".repeat(16) + "B".repeat(16) + "c".repeat(16);
        // secret with rs256
        assertThrows(IllegalStateException.class, () -> new OwnerTokenVerifier(secret, ISS, AUD, "rs256",
            b64(CURRENT), "identity-new", "", "", "", clock));
        // RSA settings in hmac mode
        assertThrows(IllegalStateException.class, () -> new OwnerTokenVerifier(secret, ISS, AUD, "hmac",
            b64(CURRENT), "", "", "", "", clock));
        // bad kid, missing key
        assertThrows(IllegalStateException.class, () -> new OwnerTokenVerifier("", ISS, AUD, "rs256",
            b64(CURRENT), "Bad Kid", "", "", "", clock));
        assertThrows(IllegalStateException.class, () -> new OwnerTokenVerifier("", ISS, AUD, "rs256",
            "", "identity-new", "", "", "", clock));
        // weak RSA key
        KeyPairGenerator weak = KeyPairGenerator.getInstance("RSA");
        weak.initialize(2048);
        String weakKey = Base64.getEncoder().encodeToString(weak.generateKeyPair().getPublic().getEncoded());
        assertThrows(IllegalStateException.class, () -> new OwnerTokenVerifier("", ISS, AUD, "rs256",
            weakKey, "identity-new", "", "", "", clock));
        // previous key: cutoff missing, too far ahead, duplicated key, cutoff without key
        assertThrows(IllegalStateException.class, () -> new OwnerTokenVerifier("", ISS, AUD, "rs256",
            b64(CURRENT), "identity-new", b64(PREVIOUS), "identity-old", "", clock));
        assertThrows(IllegalStateException.class, () -> rotating(Instant.now(), Instant.now().plusSeconds(7200)));
        assertThrows(IllegalStateException.class, () -> new OwnerTokenVerifier("", ISS, AUD, "rs256",
            b64(CURRENT), "identity-new", b64(CURRENT), "identity-old",
            Long.toString(Instant.now().plusSeconds(60).getEpochSecond()), clock));
        assertThrows(IllegalStateException.class, () -> new OwnerTokenVerifier("", ISS, AUD, "rs256",
            b64(CURRENT), "identity-new", "", "", "1900000000", clock));
        // unknown mode
        assertThrows(IllegalStateException.class, () -> new OwnerTokenVerifier("", ISS, AUD, "none",
            "", "", "", "", "", clock));
    }
}
