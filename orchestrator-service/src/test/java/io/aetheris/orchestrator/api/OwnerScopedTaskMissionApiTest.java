package io.aetheris.orchestrator.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aetheris.orchestrator.task.CreateTaskRequest;
import io.aetheris.orchestrator.task.TaskService;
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

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Issue #23 (practical scope): two real accounts, signed with the Platform
 * Identity HS256 contract, must never read or act on each other's tasks or
 * missions. Unauthenticated, forged and mis-scoped requests, and historic
 * ownerless tasks, stay invisible behind a uniform non-leaking 404.
 */
@SpringBootTest(classes = io.aetheris.orchestrator.AetherisOrchestratorApplication.class)
class OwnerScopedTaskMissionApiTest {
    // No Redis in these API tests; the cutoff lookup has its own tests.
    @MockBean SessionCutoffLookup cutoffs;
    private static final String SECRET = randomSecret();
    private static final String ISSUER = "aetheris-identity";
    private static final String AUDIENCE = "aetheris-api";
    private static final List<String> READ_WRITE = List.of("orchestrator:read", "orchestrator:write");

    @DynamicPropertySource
    static void jwt(DynamicPropertyRegistry registry) {
        registry.add("aetheris.jwt.secret", () -> SECRET);
    }

    @Autowired WebApplicationContext context;
    @Autowired TaskService tasks;
    @Autowired List<Filter> filters;
    private final ObjectMapper json = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(filters.toArray(Filter[]::new)).build();
    }

    @Test
    void eachAccountSeesAndControlsOnlyItsOwnTasks() throws Exception {
        String alice = token(4201L, READ_WRITE, AUDIENCE, SECRET, 900);
        String bob = token(4202L, READ_WRITE, AUDIENCE, SECRET, 900);

        String taskId = createTask(alice, "alice private task");

        assertTrue(ids(call(get("/api/orchestrator/tasks"), alice, 200)).contains(taskId));
        assertFalse(ids(call(get("/api/orchestrator/tasks"), bob, 200)).contains(taskId));
        call(get("/api/orchestrator/tasks/" + taskId), alice, 200);

        call(get("/api/orchestrator/tasks/" + taskId), bob, 404);
        call(get("/api/orchestrator/tasks/" + taskId + "/events/history"), bob, 404);
        call(get("/api/orchestrator/tasks/" + taskId + "/events"), bob, 404);
        call(post("/api/orchestrator/tasks/" + taskId + "/transition")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"state\":\"CANCELLED\"}"), bob, 404);

        String body = call(get("/api/orchestrator/tasks/" + taskId), alice, 200).getResponse().getContentAsString();
        assertFalse(body.contains("4201"), "the owner binding must not be serialized");
    }

    @Test
    void historicOwnerlessTasksStayInvisibleToEveryAccount() throws Exception {
        String alice = token(4301L, READ_WRITE, AUDIENCE, SECRET, 900);
        String legacy = tasks.create(new CreateTaskRequest("legacy ownerless", "noop", null)).getId().toString();
        assertFalse(ids(call(get("/api/orchestrator/tasks"), alice, 200)).contains(legacy));
        call(get("/api/orchestrator/tasks/" + legacy), alice, 404);
        call(get("/api/orchestrator/tasks/" + legacy + "/events/history"), alice, 404);
    }

    @Test
    void unauthenticatedForgedOrMisScopedRequestsGetUniform404() throws Exception {
        String alice = token(4401L, READ_WRITE, AUDIENCE, SECRET, 900);
        String taskId = createTask(alice, "alice task for denial checks");
        String path = "/api/orchestrator/tasks/" + taskId;

        assertDenied(mvc.perform(get(path)).andReturn());
        assertDenied(mvc.perform(get(path).header("X-Aetheris-User-Id", "4401")
                .header("X-Aetheris-Owner-Id", "user:4401").header("X-Aetheris-Scopes", "orchestrator:read")).andReturn());
        assertDenied(mvc.perform(get(path).header("Authorization", "Bearer not.a.jwt")).andReturn());
        assertDenied(call(get(path), token(4401L, READ_WRITE, AUDIENCE, randomSecret(), 900), 404));
        assertDenied(call(get(path), token(4401L, READ_WRITE, "aetheris-other", SECRET, 900), 404));
        assertDenied(call(get(path), token(4401L, READ_WRITE, AUDIENCE, SECRET, -60), 404));
        assertDenied(call(get(path), token(4401L, List.of("users:read"), AUDIENCE, SECRET, 900), 404));
        // read scope alone cannot write
        assertDenied(call(post("/api/orchestrator/tasks").contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"x\",\"command\":\"y\"}"),
                token(4401L, List.of("orchestrator:read"), AUDIENCE, SECRET, 900), 404));
    }

    @Test
    void missionsAreOwnerScopedAndCannotAttachAnotherAccountsTask() throws Exception {
        String alice = token(4501L, READ_WRITE, AUDIENCE, SECRET, 900);
        String bob = token(4502L, READ_WRITE, AUDIENCE, SECRET, 900);
        String aliceTask = createTask(alice, "alice mission task");
        String bobTask = createTask(bob, "bob task");

        String mission = json.readTree(call(post("/api/orchestrator/missions").contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"alice mission\",\"objective\":\"private objective\"}"), alice, 200)
                .getResponse().getContentAsString()).get("id").asText();
        call(post("/api/orchestrator/missions/" + mission + "/tasks/" + aliceTask), alice, 200);

        assertTrue(ids(call(get("/api/orchestrator/missions"), alice, 200)).contains(mission));
        assertFalse(ids(call(get("/api/orchestrator/missions"), bob, 200)).contains(mission));
        call(get("/api/orchestrator/missions/" + mission + "/messages"), bob, 404);
        call(get("/api/orchestrator/missions/" + mission + "/task-events"), bob, 404);
        call(post("/api/orchestrator/missions/" + mission + "/tasks/" + bobTask), bob, 404);
        call(post("/api/orchestrator/missions/" + mission + "/tasks/" + bobTask), alice, 404);
    }

    @Test
    void globalLiveEventStreamStaysClosedEvenWithAValidToken() throws Exception {
        call(get("/api/orchestrator/live/events"), token(4601L, READ_WRITE, AUDIENCE, SECRET, 900), 404);
    }

    private String createTask(String bearer, String title) throws Exception {
        return json.readTree(call(post("/api/orchestrator/tasks").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("title", title, "command", "noop"))), bearer, 200)
                .getResponse().getContentAsString()).get("id").asText();
    }

    private MvcResult call(MockHttpServletRequestBuilder request, String bearer, int expected) throws Exception {
        MvcResult result = mvc.perform(request.header("Authorization", "Bearer " + bearer)).andReturn();
        assertEquals(expected, result.getResponse().getStatus(), request.toString());
        return result;
    }

    private static void assertDenied(MvcResult result) {
        assertEquals(404, result.getResponse().getStatus());
        assertEquals("no-store", result.getResponse().getHeader("Cache-Control"));
    }

    private List<String> ids(MvcResult result) throws Exception {
        JsonNode array = json.readTree(result.getResponse().getContentAsString());
        return java.util.stream.StreamSupport.stream(array.spliterator(), false).map(n -> n.get("id").asText()).toList();
    }

    private static String token(long uid, List<String> scopes, String audience, String secret, long lifetimeSeconds) {
        SecretKey key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        Instant now = Instant.now();
        Instant issued = lifetimeSeconds > 0 ? now : now.minusSeconds(900);
        return Jwts.builder().issuer(ISSUER).audience().add(audience).and()
                .subject("user" + uid + "@example.invalid").claim("uid", uid).claim("role", "DEVELOPER")
                .claim("scopes", scopes).issuedAt(Date.from(issued))
                .expiration(Date.from(now.plusSeconds(lifetimeSeconds))).signWith(key).compact();
    }

    private static String randomSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
