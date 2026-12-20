package io.aetheris.orchestrator.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Tenancy PR 2 (issue #251): tokens carrying an organization see all of that
 * organization's tasks and missions; only the creator or an org OWNER/ADMIN
 * changes them; other organizations get 404.
 */
@SpringBootTest(classes = io.aetheris.orchestrator.AetherisOrchestratorApplication.class)
class OrgScopedTaskMissionApiTest {
    // No Redis in these API tests; the cutoff lookup has its own tests.
    @MockBean SessionCutoffLookup cutoffs;
    private static final String SECRET = secret();

    @DynamicPropertySource
    static void jwt(DynamicPropertyRegistry registry) {
        registry.add("aetheris.jwt.secret", () -> SECRET);
    }

    @Autowired WebApplicationContext context;
    @Autowired List<Filter> filters;
    private final ObjectMapper json = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(filters.toArray(Filter[]::new)).build();
    }

    @Test
    void organizationMembersShareTasksButOnlyCreatorOrManagersChangeThem() throws Exception {
        String alice = token(5101L, 77L, "MEMBER");
        String bob = token(5102L, 77L, "MEMBER");
        String dave = token(5103L, 77L, "ADMIN");
        String carol = token(5104L, 88L, "OWNER");

        String task = json.readTree(call(post("/api/orchestrator/tasks").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("title", "org task", "command", "noop"))), alice, 200)
            .getResponse().getContentAsString()).get("id").asText();

        assertTrue(ids(call(get("/api/orchestrator/tasks"), bob, 200)).contains(task));
        call(get("/api/orchestrator/tasks/" + task), bob, 200);
        call(get("/api/orchestrator/tasks/" + task + "/events/history"), bob, 200);

        assertFalse(ids(call(get("/api/orchestrator/tasks"), carol, 200)).contains(task));
        call(get("/api/orchestrator/tasks/" + task), carol, 404);

        call(post("/api/orchestrator/tasks/" + task + "/transition").contentType(MediaType.APPLICATION_JSON)
            .content("{\"state\":\"CANCELLED\"}"), bob, 403);
        call(post("/api/orchestrator/tasks/" + task + "/transition").contentType(MediaType.APPLICATION_JSON)
            .content("{\"state\":\"CANCELLED\"}"), dave, 200);
    }

    @Test
    void organizationMissionsAreSharedAndIsolated() throws Exception {
        String alice = token(5201L, 91L, "OWNER");
        String bob = token(5202L, 91L, "MEMBER");
        String carol = token(5203L, 92L, "OWNER");
        String mission = json.readTree(call(post("/api/orchestrator/missions").contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"org mission\",\"objective\":\"shared\"}"), alice, 200)
            .getResponse().getContentAsString()).get("id").asText();
        assertTrue(ids(call(get("/api/orchestrator/missions"), bob, 200)).contains(mission));
        call(get("/api/orchestrator/missions/" + mission + "/messages"), bob, 200);
        call(get("/api/orchestrator/missions/" + mission + "/messages"), carol, 404);
        assertFalse(ids(call(get("/api/orchestrator/missions"), carol, 200)).contains(mission));
    }

    @Test
    void projectIsANarrowingLabelAndNeverWidensAccess() throws Exception {
        String alice = token(5401L, 77L, "MEMBER");
        String bob = token(5402L, 77L, "MEMBER");
        String carol = token(5403L, 88L, "OWNER");

        JsonNode red = json.readTree(createTask(alice, "red", 5L).getResponse().getContentAsString());
        String redId = red.get("id").asText();
        assertEquals(5L, red.get("projectId").asLong());
        String blueId = json.readTree(createTask(alice, "blue", 6L).getResponse().getContentAsString()).get("id").asText();
        JsonNode none = json.readTree(createTask(alice, "none", null).getResponse().getContentAsString());
        assertTrue(none.get("projectId") == null || none.get("projectId").isNull());
        String noneId = none.get("id").asText();
        // Same project number in another organization: a different tenant, never mixed in.
        String otherOrgId = json.readTree(createTask(carol, "other org", 5L).getResponse().getContentAsString()).get("id").asText();

        List<String> inProject = ids(call(get("/api/orchestrator/tasks").param("projectId", "5"), bob, 200));
        assertTrue(inProject.contains(redId));
        assertFalse(inProject.contains(blueId));
        assertFalse(inProject.contains(noneId));
        assertFalse(inProject.contains(otherOrgId));

        List<String> everything = ids(call(get("/api/orchestrator/tasks"), bob, 200));
        assertTrue(everything.containsAll(List.of(redId, blueId, noneId)));
        assertFalse(everything.contains(otherOrgId));

        // The filter cannot be used to reach another organization's tasks.
        assertFalse(ids(call(get("/api/orchestrator/tasks").param("projectId", "5"), carol, 200)).contains(redId));
        call(get("/api/orchestrator/tasks/" + redId), carol, 404);
        // A member of the same organization may still read by id, as before.
        call(get("/api/orchestrator/tasks/" + redId), bob, 200);
    }

    @Test
    void invalidProjectIdsAreRejected() throws Exception {
        String alice = token(5411L, 77L, "MEMBER");
        for (String bad : List.of("0", "-3")) {
            call(post("/api/orchestrator/tasks").contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"t\",\"command\":\"c\",\"projectId\":" + bad + "}"), alice, 400);
        }
        call(get("/api/orchestrator/tasks").param("projectId", "abc"), alice, 400);
        call(get("/api/orchestrator/tasks").param("projectId", "0"), alice, 400);
        // A token without an organization has no tenant to scope a project under.
        call(post("/api/orchestrator/tasks").contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"t\",\"command\":\"c\",\"projectId\":5}"), tokenWithoutOrg(5412L), 400);
    }

    private MvcResult createTask(String bearer, String title, Long projectId) throws Exception {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("title", title);
        body.put("command", "noop");
        if (projectId != null) body.put("projectId", projectId);
        return call(post("/api/orchestrator/tasks").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(body)), bearer, 200);
    }

    private static String tokenWithoutOrg(long uid) {
        Instant now = Instant.now();
        return Jwts.builder().issuer("aetheris-identity").audience().add("aetheris-api").and()
            .subject("user" + uid + "@example.invalid").claim("uid", uid)
            .claim("scopes", List.of("orchestrator:read", "orchestrator:write"))
            .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(600)))
            .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
    }

    @Test
    void malformedOrganizationClaimsAreDenied() throws Exception {
        call(get("/api/orchestrator/tasks"), token(5301L, 77L, "SUPERUSER"), 404);
        call(get("/api/orchestrator/tasks"), token(5301L, -1L, "MEMBER"), 404);
    }

    private MvcResult call(MockHttpServletRequestBuilder request, String bearer, int expected) throws Exception {
        MvcResult result = mvc.perform(request.header("Authorization", "Bearer " + bearer)).andReturn();
        assertEquals(expected, result.getResponse().getStatus(), request.toString());
        return result;
    }

    private List<String> ids(MvcResult result) throws Exception {
        JsonNode array = json.readTree(result.getResponse().getContentAsString());
        return StreamSupport.stream(array.spliterator(), false).map(n -> n.get("id").asText()).toList();
    }

    private static String token(long uid, long org, String orgRole) {
        Instant now = Instant.now();
        return Jwts.builder().issuer("aetheris-identity").audience().add("aetheris-api").and()
            .subject("user" + uid + "@example.invalid").claim("uid", uid)
            .claim("scopes", List.of("orchestrator:read", "orchestrator:write"))
            .claim("org", org).claim("orgRole", orgRole)
            .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(600)))
            .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
    }

    private static String secret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
