package io.aetheris.orchestrator.api;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Platforms running Identity in RS256 mode (pinned public key + kid, like the
 * Platform services) must get owner-scoped task access, not a blanket 404.
 */
@SpringBootTest(classes = io.aetheris.orchestrator.AetherisOrchestratorApplication.class)
class OwnerScopedRs256ApiTest {
    // No Redis in these API tests; the cutoff lookup has its own tests.
    @MockBean SessionCutoffLookup cutoffs;
    private static final KeyPair CURRENT = rsa();
    private static final KeyPair OTHER = rsa();
    private static final String KID = "identity-2026-12";

    @DynamicPropertySource
    static void jwt(DynamicPropertyRegistry registry) {
        registry.add("aetheris.jwt.mode", () -> "rs256");
        registry.add("aetheris.jwt.secret", () -> "");
        registry.add("aetheris.jwt.kid", () -> KID);
        registry.add("aetheris.jwt.rsa-public-key-x509-base64",
            () -> Base64.getEncoder().encodeToString(CURRENT.getPublic().getEncoded()));
    }

    @Autowired WebApplicationContext context;
    @Autowired List<Filter> filters;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(filters.toArray(Filter[]::new)).build();
    }

    @Test
    void rs256TokenFromThePinnedKeyGetsOwnerScopedAccess() throws Exception {
        String alice = rsToken(CURRENT.getPrivate(), KID, 4701L);
        status(post("/api/orchestrator/tasks").contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"rs256 task\",\"command\":\"noop\"}"), alice, 200);
        status(get("/api/orchestrator/tasks"), alice, 200);
    }

    @Test
    void otherKeysWrongKidAndHmacTokensAreDenied() throws Exception {
        status(get("/api/orchestrator/tasks"), rsToken(OTHER.getPrivate(), KID, 4702L), 404);
        status(get("/api/orchestrator/tasks"), rsToken(CURRENT.getPrivate(), "identity-other", 4702L), 404);
        String hmac = Jwts.builder().header().keyId(KID).and().issuer("aetheris-identity")
            .audience().add("aetheris-api").and().subject("u@example.invalid").claim("uid", 4702L)
            .claim("scopes", List.of("orchestrator:read")).issuedAt(new Date())
            .expiration(Date.from(Instant.now().plusSeconds(600)))
            .signWith(Keys.hmacShaKeyFor("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)))
            .compact();
        status(get("/api/orchestrator/tasks"), hmac, 404);
    }

    private void status(MockHttpServletRequestBuilder request, String bearer, int expected) throws Exception {
        assertEquals(expected, mvc.perform(request.header("Authorization", "Bearer " + bearer))
            .andReturn().getResponse().getStatus());
    }

    static String rsToken(PrivateKey key, String kid, long uid) {
        Instant now = Instant.now();
        return Jwts.builder().header().keyId(kid).and().issuer("aetheris-identity")
            .audience().add("aetheris-api").and().subject("user" + uid + "@example.invalid")
            .claim("uid", uid).claim("scopes", List.of("orchestrator:read", "orchestrator:write"))
            .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(600)))
            .signWith(key, Jwts.SIG.RS256).compact();
    }

    static KeyPair rsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(3072);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
