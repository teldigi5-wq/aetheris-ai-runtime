package io.aetheris.orchestrator.api;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Instant logout on the runtime's DIRECT port (follows platform #487 and #495).
 * Identity writes a per-account not-before cutoff on logout; the Gateway, User
 * and Audit already enforce it. The runtime verifies owner tokens itself, so a
 * logged-out access token must stop working here too, without the Gateway.
 * Denials keep the runtime's uniform no-store 404; a lookup outage fails closed
 * with 503. Only signature-verified tokens cost a lookup and nothing is cached.
 */
class OwnerSessionCutoffTest {
    private static final String SECRET = randomSecret();
    private static final String ISSUER = "aetheris-identity";
    private static final String AUDIENCE = "aetheris-api";
    private static final String PATH = "/api/orchestrator/tasks";
    private static final Instant ISSUED = Instant.now().minusSeconds(60);

    @RestController
    static class Probe {
        @GetMapping(PATH)
        String tasks() {
            return "[]";
        }
    }

    private static String randomSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).substring(0, 32);
    }

    private MockMvc mvc(SessionCutoffLookup lookup) {
        OwnerTokenVerifier verifier = new OwnerTokenVerifier(SECRET, ISSUER, AUDIENCE, Clock.systemUTC());
        return MockMvcBuilders.standaloneSetup(new Probe())
            .addFilters(new OwnerlessTaskMissionHttpFilter(verifier, lookup)).build();
    }

    private static String token(long uid, List<String> scopes, String secret, Instant issuedAt, Instant expires) {
        return Jwts.builder().issuer(ISSUER).audience().add(AUDIENCE).and()
            .subject("synthetic-cutoff@example.invalid").claim("uid", uid).claim("scopes", scopes)
            .issuedAt(Date.from(issuedAt)).expiration(Date.from(expires))
            .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256).compact();
    }

    private static String good() {
        return token(77L, List.of("orchestrator:read", "orchestrator:write"), SECRET, ISSUED, Instant.now().plusSeconds(600));
    }

    private static void assertUniformDenial(MvcResult result) {
        assertEquals(404, result.getResponse().getStatus());
        assertEquals("no-store", result.getResponse().getHeader("Cache-Control"));
    }

    @Test
    void verifiedOwnerCarriesTheSignedIssuedAt() {
        OwnerTokenVerifier verifier = new OwnerTokenVerifier(SECRET, ISSUER, AUDIENCE, Clock.systemUTC());
        assertEquals(ISSUED.getEpochSecond(), verifier.verify(good()).orElseThrow().issuedAt());
    }

    @Test
    void tokenIssuedBeforeTheCutoffGetsTheUniformDenial() throws Exception {
        MockMvc mvc = mvc(uid -> ISSUED.getEpochSecond() + 1);
        assertUniformDenial(mvc.perform(get(PATH).header("Authorization", "Bearer " + good())).andReturn());
    }

    @Test
    void tokenIssuedAtOrAfterTheCutoffAndNoCutoffAreAllowed() throws Exception {
        for (long cutoff : new long[] {0L, ISSUED.getEpochSecond() - 100, ISSUED.getEpochSecond()}) {
            assertEquals(200, mvc(uid -> cutoff).perform(get(PATH).header("Authorization", "Bearer " + good()))
                .andReturn().getResponse().getStatus(), "cutoff " + cutoff);
        }
    }

    @Test
    void lookupFailureFailsClosedWith503AndNoStore() throws Exception {
        for (SessionCutoffLookup broken : List.<SessionCutoffLookup>of(
                uid -> { throw new java.io.IOException("test-only redis unreachable"); },
                uid -> { throw new IllegalStateException("test-only malformed cutoff"); })) {
            MvcResult result = mvc(broken).perform(get(PATH).header("Authorization", "Bearer " + good())).andReturn();
            assertEquals(503, result.getResponse().getStatus());
            assertEquals("no-store", result.getResponse().getHeader("Cache-Control"));
        }
    }

    @Test
    void lookupGetsTheVerifiedAccountOncePerRequestAndNothingIsCached() throws Exception {
        AtomicLong seen = new AtomicLong();
        AtomicInteger calls = new AtomicInteger();
        MockMvc mvc = mvc(uid -> { seen.set(uid); calls.incrementAndGet(); return 0L; });
        mvc.perform(get(PATH).header("Authorization", "Bearer " + good())).andExpect(r -> assertEquals(200, r.getResponse().getStatus()));
        mvc.perform(get(PATH).header("Authorization", "Bearer " + good())).andExpect(r -> assertEquals(200, r.getResponse().getStatus()));
        assertEquals(77L, seen.get());
        assertEquals(2, calls.get(), "one lookup per request, no cached allow decision");
    }

    @Test
    void unverifiedAndUnprotectedRequestsNeverCostALookup() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        MockMvc mvc = mvc(uid -> { calls.incrementAndGet(); return 0L; });
        assertUniformDenial(mvc.perform(get(PATH)).andReturn());
        assertUniformDenial(mvc.perform(get(PATH).header("Authorization", "Bearer not-a-token")).andReturn());
        String forged = token(77L, List.of("orchestrator:read"), randomSecret(), ISSUED, Instant.now().plusSeconds(600));
        assertUniformDenial(mvc.perform(get(PATH).header("Authorization", "Bearer " + forged)).andReturn());
        String expired = token(77L, List.of("orchestrator:read"), SECRET, Instant.now().minusSeconds(900), Instant.now().minusSeconds(300));
        assertUniformDenial(mvc.perform(get(PATH).header("Authorization", "Bearer " + expired)).andReturn());
        mvc.perform(get("/actuator/health")).andReturn();
        assertEquals(0, calls.get(), "Redis is only consulted for signature-verified tokens on protected paths");
    }

    @Test
    void aRevokedTokenStaysDeniedEvenWithTheRightScope() throws Exception {
        MockMvc mvc = mvc(uid -> Long.MAX_VALUE);
        assertUniformDenial(mvc.perform(get(PATH).header("Authorization", "Bearer " + good())).andReturn());
        assertTrue(good().length() > 0);
    }
}
