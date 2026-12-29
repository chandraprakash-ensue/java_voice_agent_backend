package com.calling.agent_server.call;

import com.calling.agent_server.auth.service.JwtService;
import com.calling.agent_server.call.entity.CallLog;
import com.calling.agent_server.call.enums.CallDirection;
import com.calling.agent_server.call.enums.CallStatus;
import com.calling.agent_server.call.repository.CallLogRepository;
import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class InternalCallIntegrationTest extends PostgresIntegrationTest {

    private static final String ENDPOINT = "/api/v1/internal/calls";
    private static final String ACCOUNT = "AC" + "a".repeat(32);
    private static final String NUMBER_A = "+919000000001";
    private static final String NUMBER_B = "+919000000002";
    private static final String NUMBER_C = "+919000000003";
    private static final String NUMBER_STALE = "+919000000004";
    private static final Instant STARTED_AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();
    private static final UUID AGENT_A = UUID.randomUUID();
    private static final UUID AGENT_B = UUID.randomUUID();
    private static final UUID AGENT_C = UUID.randomUUID();
    private static final UUID USER_A = UUID.randomUUID();
    private static final UUID USER_B = UUID.randomUUID();
    private static final String TOKEN_A = "internal-test-a-012345678901234567890123";
    private static final String TOKEN_B = "internal-test-b-012345678901234567890123";
    private static final String TOKEN_C = "internal-test-c-012345678901234567890123";
    private static final String TOKEN_STALE = "internal-test-stale-01234567890123456789";
    private static final String TOKEN_REPLICA = "internal-test-replica-01234567890123456789";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;
    @Autowired private CallLogRepository callLogRepository;
    @Autowired private JwtService jwtService;

    @DynamicPropertySource
    static void workers(DynamicPropertyRegistry registry) {
        registry.add("app.calls.bucket", () -> "private-calls");
        registry.add("JAVA_DISPATCH_TOKEN", () -> "outbound-test-dispatch-token-0123456789");
        registry.add("app.outbound.routes[0].tenant-id", TENANT_A::toString);
        registry.add("app.outbound.routes[0].agent-id", AGENT_A::toString);
        registry.add("app.outbound.routes[0].worker-id", () -> "outbound");
        registry.add("app.outbound.routes[0].caller-number", () -> NUMBER_A);
        registry.add("app.outbound.routes[0].worker-url", () -> "http://127.0.0.1:1");
        worker(registry, 0, "first", TOKEN_A, TENANT_A, AGENT_A, NUMBER_A);
        worker(registry, 1, "same-tenant", TOKEN_B, TENANT_A, AGENT_B, NUMBER_B);
        worker(registry, 2, "other-tenant", TOKEN_C, TENANT_B, AGENT_C, NUMBER_C);
        worker(registry, 3, "stale", TOKEN_STALE, TENANT_A, AGENT_C, NUMBER_STALE);
        worker(registry, 4, "replica", TOKEN_REPLICA, TENANT_A, AGENT_A, NUMBER_A);
        registry.add("app.internal.workers[5].id", () -> "outbound");
        registry.add("app.internal.workers[5].token", () -> "outbound-test-worker-token-01234567890");
    }

    private static void worker(DynamicPropertyRegistry registry, int index, String id, String token,
                               UUID tenantId, UUID agentId, String number) {
        String prefix = "app.internal.workers[" + index + "].";
        registry.add(prefix + "id", () -> id);
        registry.add(prefix + "token", () -> token);
        registry.add(prefix + "routes[0].tenant-id", tenantId::toString);
        registry.add(prefix + "routes[0].agent-id", agentId::toString);
        registry.add(prefix + "routes[0].twilio-account-sid", () -> ACCOUNT);
        registry.add(prefix + "routes[0].called-number", () -> number);
    }

    @BeforeEach
    void createFixture() {
        createTenant(TENANT_A, USER_A);
        createTenant(TENANT_B, USER_B);
        createAgent(AGENT_A, TENANT_A, USER_A);
        createAgent(AGENT_B, TENANT_A, USER_A);
        createAgent(AGENT_C, TENANT_B, USER_B);
        jdbc.update("""
                UPDATE voice_agent_platform.agents SET settings='{"provider":"ELEVENLABS","voiceId":"sample_voice"}',
                provider_agent_id='agent_test', provisioning_status='READY', last_synced_at=now(),
                provisioned_worker_id='outbound' WHERE id=?
                """, AGENT_A);
    }

    @AfterEach
    void cleanCommittedFixtures() {
        // The concurrency test uses independent committed transactions.
        if (!TestTransaction.isActive()) {
            jdbc.update("DELETE FROM voice_agent_platform.call_turns WHERE call_id IN (SELECT id FROM voice_agent_platform.call_logs WHERE tenant_id IN (?, ?))", TENANT_A, TENANT_B);
            jdbc.update("DELETE FROM voice_agent_platform.call_logs WHERE tenant_id IN (?, ?)", TENANT_A, TENANT_B);
            jdbc.update("DELETE FROM voice_agent_platform.agents WHERE id IN (?, ?, ?)", AGENT_A, AGENT_B, AGENT_C);
            jdbc.update("DELETE FROM voice_agent_platform.users WHERE id IN (?, ?)", USER_A, USER_B);
            jdbc.update("DELETE FROM voice_agent_platform.tenants WHERE id IN (?, ?)", TENANT_A, TENANT_B);
        }
    }

    @Test
    void reservesOutboundCallOnceAndAcceptsUpdatesOnlyFromAssignedWorker() throws Exception {
        String key = UUID.randomUUID().toString();
        String jwt = tenantToken(USER_A);
        MvcResult first = dial(jwt, key, AGENT_A, NUMBER_B).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.agentId").value(AGENT_A.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED")).andReturn();
        String id = JSON.readTree(first.getResponse().getContentAsString()).get("callId").asString();
        dial(jwt, key, AGENT_A, NUMBER_B).andExpect(status().isAccepted()).andExpect(jsonPath("$.callId").value(id));
        dial(jwt, key, AGENT_A, NUMBER_C).andExpect(status().isConflict());
        assertThat(callLogRepository.findPendingOutbound()).anyMatch(entry -> entry.getId().toString().equals(id)
                && entry.getWorkerId().equals("outbound") && entry.getFromNumber().equals(NUMBER_A)
                && JSON.readTree(entry.getRuntime()).path("providerAgentId").asString().equals("agent_test")
                && JSON.readTree(entry.getRuntime()).path("agentName").asString().equals("Internal API Test"));
        String token = "outbound-test-worker-token-01234567890";
        String sid = newSid();
        for (String lifecycle : new String[]{"IN_PROGRESS", "RINGING", "CONNECTED", "COMPLETED"}) {
            String body = """
                    {"callSid":"%s","status":"%s"}
                    """.formatted(sid, lifecycle);
            mockMvc.perform(patch(ENDPOINT + "/" + id).header("Authorization", "Bearer " + TOKEN_A)
                    .contentType("application/json").content(body)).andExpect(status().isNotFound());
            mockMvc.perform(patch(ENDPOINT + "/" + id).header("Authorization", "Bearer " + token)
                    .contentType("application/json").content(body)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(lifecycle));
        }
        dial(jwt, key, AGENT_A, NUMBER_B).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.callId").value(id)).andExpect(jsonPath("$.callSid").value(sid));
    }

    @Test
    void outboundRequiresUserAuthorizationAndPublishedTenantAgent() throws Exception {
        String key = UUID.randomUUID().toString();
        String jwt = tenantToken(USER_A);
        dial(TOKEN_A, key, AGENT_A, NUMBER_B).andExpect(status().isUnauthorized());
        dial(jwt, key, AGENT_C, NUMBER_B).andExpect(status().isNotFound());
        dial(jwt, key, AGENT_B, NUMBER_B).andExpect(status().isServiceUnavailable());
        dial(jwt, key, AGENT_A, "1234").andExpect(status().isBadRequest());
        jdbc.update("UPDATE voice_agent_platform.agents SET status='DRAFT' WHERE id=?", AGENT_A);
        dial(jwt, key, AGENT_A, NUMBER_B).andExpect(status().isConflict());
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "BUSY", "CANCELED", "NO_ANSWER"})
    void terminalOutboundCallbacksRecoverUnconfirmedDispatchAndIgnoreDelayedRinging(String terminal) throws Exception {
        MvcResult result = dial(tenantToken(USER_A), UUID.randomUUID().toString(), AGENT_A, NUMBER_B)
                .andExpect(status().isAccepted()).andReturn();
        String id = JSON.readTree(result.getResponse().getContentAsString()).get("callId").asString();
        String authorization = "Bearer outbound-test-worker-token-01234567890";
        String unconfirmed = """
                {"status":"IN_PROGRESS","failureReason":"TWILIO_DISPATCH_UNCONFIRMED"}
                """;
        mockMvc.perform(patch(ENDPOINT + "/" + id).header("Authorization", authorization)
                .contentType("application/json").content(unconfirmed)).andExpect(status().isOk())
                .andExpect(jsonPath("$.failureReason").value("TWILIO_DISPATCH_UNCONFIRMED"));

        String sid = newSid();
        mockMvc.perform(patch(ENDPOINT + "/" + id).header("Authorization", authorization)
                .contentType("application/json").content("""
                        {"callSid":"%s","status":"%s","providerSequence":2}
                        """.formatted(sid, terminal))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(terminal)).andExpect(jsonPath("$.failureReason").isEmpty());
        mockMvc.perform(patch(ENDPOINT + "/" + id).header("Authorization", authorization)
                .contentType("application/json").content("""
                        {"status":"RINGING","providerSequence":1}
                        """)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value(terminal));
        mockMvc.perform(get(ENDPOINT + "/by-sid/" + sid).header("Authorization", authorization))
                .andExpect(status().isOk()).andExpect(jsonPath("$.callId").value(id));
    }

    private String tenantToken(UUID userId) {
        return jwtService.generateToken(entityManager.find(User.class, userId));
    }

    private ResultActions dial(String token, String key, UUID agent, String number) throws Exception {
        return mockMvc.perform(post("/api/v1/calls").header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", key).contentType("application/json")
                .content("""
                        {"agentId":"%s","toNumber":"%s","customerName":"Example"}
                        """.formatted(agent, number)));
    }

    @Test
    void registersUsingTrustedRouteAndReplaysCurrentIdentityWithoutOverwritingCall() throws Exception {
        String sid = newSid();
        String request = body(sid, ACCOUNT, NUMBER_A);
        MvcResult result = register(TOKEN_A, request)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.agentId").value(AGENT_A.toString()))
                .andExpect(jsonPath("$.callSid").value(sid))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andReturn();
        JsonNode identity = response(result);
        assertThat(identity.size()).isEqualTo(5);
        CallLog saved = callLogRepository.findByCallSid(sid).orElseThrow();
        assertThat(saved.getId()).isEqualTo(UUID.fromString(identity.get("callId").asText()));
        assertThat(saved.getDirection()).isEqualTo(CallDirection.INBOUND);
        assertThat(saved.getFromNumber()).isEqualTo("anonymous");
        assertThat(saved.getToNumber()).isEqualTo(NUMBER_A);
        assertThat(saved.getStartedAt()).isEqualTo(STARTED_AT);
        assertThat(saved.getMetadata().get("twilioAccountSid").asText()).isEqualTo(ACCOUNT);
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getAgent().getStatus().name()).isEqualTo("PUBLISHED");

        saved.setStatus(CallStatus.CONNECTED);
        entityManager.flush();
        entityManager.clear();
        Instant updatedAt = callLogRepository.findByCallSid(sid).orElseThrow().getUpdatedAt();
        entityManager.clear();

        register(TOKEN_REPLICA, request.replace("anonymous", "+919999999999")
                        .replace(STARTED_AT.toString(), "2026-01-01T00:01:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.callId").value(identity.get("callId").asText()))
                .andExpect(jsonPath("$.status").value("CONNECTED"));
        lookup(TOKEN_A, sid).andExpect(status().isOk())
                .andExpect(jsonPath("$.callId").value(identity.get("callId").asText()));
        CallLog unchanged = callLogRepository.findByCallSid(sid).orElseThrow();
        assertThat(unchanged.getFromNumber()).isEqualTo("anonymous");
        assertThat(unchanged.getStartedAt()).isEqualTo(STARTED_AT);
        assertThat(unchanged.getUpdatedAt()).isEqualTo(updatedAt);
        assertThat(count(sid)).isEqualTo(1);
    }

    @Test
    void isolatesAgentsAndTenantsAndRejectsConflictingOwnership() throws Exception {
        String sid = newSid();
        register(TOKEN_C, body(sid, ACCOUNT, NUMBER_C)).andExpect(status().isCreated());
        lookup(TOKEN_C, sid).andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(TENANT_B.toString()))
                .andExpect(jsonPath("$.agentId").value(AGENT_C.toString()));
        lookup(TOKEN_A, sid).andExpect(status().isNotFound());
        lookup(TOKEN_STALE, sid).andExpect(status().isNotFound());
        register(TOKEN_A, body(sid, ACCOUNT, NUMBER_A)).andExpect(status().isConflict());

        String sameTenantSid = newSid();
        register(TOKEN_A, body(sameTenantSid, ACCOUNT, NUMBER_A)).andExpect(status().isCreated());
        lookup(TOKEN_B, sameTenantSid).andExpect(status().isNotFound());
        register(TOKEN_B, body(sameTenantSid, ACCOUNT, NUMBER_B)).andExpect(status().isConflict());
        lookup(TOKEN_A, newSid()).andExpect(status().isNotFound());
        assertThat(count(sid)).isEqualTo(1);
        assertThat(count(sameTenantSid)).isEqualTo(1);
    }

    @Test
    void excludesSoftDeletedCallsAndKeepsTheirSidsReserved() throws Exception {
        String sid = newSid();
        String request = body(sid, ACCOUNT, NUMBER_A);
        register(TOKEN_A, request).andExpect(status().isCreated());
        CallLog call = callLogRepository.findByCallSid(sid).orElseThrow();
        call.markDeleted();
        entityManager.flush();
        entityManager.clear();

        lookup(TOKEN_A, sid).andExpect(status().isNotFound());
        register(TOKEN_A, request).andExpect(status().isNotFound());
        register(TOKEN_B, body(sid, ACCOUNT, NUMBER_B)).andExpect(status().isConflict());
        assertThat(count(sid)).isEqualTo(1);
        assertThat(callLogRepository.findByCallSid(sid).orElseThrow().getDeletedAt()).isNotNull();
    }

    @Test
    void deniesUnknownOrUnassignedRoutesAndInconsistentDatabaseMappings() throws Exception {
        String sid = newSid();
        register(TOKEN_A, body(sid, "AC" + "b".repeat(32), NUMBER_A)).andExpect(status().isForbidden());
        register(TOKEN_A, body(sid, ACCOUNT, "+919000000099")).andExpect(status().isForbidden());
        register(TOKEN_A, body(sid, ACCOUNT, NUMBER_B)).andExpect(status().isForbidden());
        register(TOKEN_STALE, body(sid, ACCOUNT, NUMBER_STALE)).andExpect(status().isForbidden());
        assertThat(count(sid)).isZero();
    }

    @Test
    void rejectsRegistrationForUnavailableAgentsAndTenants() throws Exception {
        jdbc.update("UPDATE voice_agent_platform.agents SET deleted_at = now() WHERE id = ?", AGENT_A);
        jdbc.update("UPDATE voice_agent_platform.tenants SET status = 'SUSPENDED' WHERE id = ?", TENANT_B);
        String sid = newSid();
        register(TOKEN_A, body(sid, ACCOUNT, NUMBER_A)).andExpect(status().isForbidden());
        register(TOKEN_C, body(sid, ACCOUNT, NUMBER_C)).andExpect(status().isForbidden());
        assertThat(count(sid)).isZero();
    }

    @Test
    void separatesWorkerCredentialsFromUserJwtAuthentication() throws Exception {
        String sid = newSid();
        String request = body(sid, ACCOUNT, NUMBER_A);
        mockMvc.perform(post(ENDPOINT).contentType("application/json").content(request))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(ENDPOINT + "/by-sid/" + sid)).andExpect(status().isUnauthorized());
        register("unknown-token", request).andExpect(status().isUnauthorized());
        lookup("unknown-token", sid).andExpect(status().isUnauthorized());

        User user = User.createSuperAdmin("Internal Test Admin", "internal@example.test", "unused");
        UUID userId = UUID.randomUUID();
        ReflectionTestUtils.setField(user, "id", userId);
        String jwt = jwtService.generateToken(user);
        register(jwt, request).andExpect(status().isUnauthorized());
        lookup(jwt, sid).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(userId.toString()));
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + TOKEN_A))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/internal/unknown").header("Authorization", "Bearer " + TOKEN_A))
                .andExpect(status().isForbidden());
        assertThat(count(sid)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"OUTBOUND", "inbound", ""})
    void rejectsInvalidDirection(String direction) throws Exception {
        String sid = newSid();
        register(TOKEN_A, body(sid, ACCOUNT, NUMBER_A).replace("INBOUND", direction))
                .andExpect(status().isBadRequest());
        assertThat(count(sid)).isZero();
    }

    @Test
    void validatesCallSidAccountNumberAndStartTime() throws Exception {
        String sid = newSid();
        register(TOKEN_A, body("invalid-sid", ACCOUNT, NUMBER_A)).andExpect(status().isBadRequest());
        register(TOKEN_A, body(sid, "invalid-account", NUMBER_A)).andExpect(status().isBadRequest());
        register(TOKEN_A, body(sid, ACCOUNT, "not-e164")).andExpect(status().isBadRequest());
        register(TOKEN_A, body(sid, ACCOUNT, NUMBER_A).replace("\"startedAt\"", "\"otherField\""))
                .andExpect(status().isBadRequest());
        lookup(TOKEN_A, "invalid-sid").andExpect(status().isBadRequest());
        assertThat(count(sid)).isZero();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentRetriesCreateExactlyOneCall() throws Exception {
        String sid = newSid();
        String request = body(sid, ACCOUNT, NUMBER_A);
        CountDownLatch ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                ready.countDown();
                if (!ready.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Concurrent registration did not start");
                }
                return register(TOKEN_A, request).andReturn();
            });
            var second = executor.submit(() -> {
                ready.countDown();
                if (!ready.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Concurrent registration did not start");
                }
                return register(TOKEN_REPLICA, request).andReturn();
            });
            MvcResult firstResult = first.get(30, TimeUnit.SECONDS);
            MvcResult secondResult = second.get(30, TimeUnit.SECONDS);
            assertThat(firstResult.getResponse().getStatus()).isIn(200, 201);
            assertThat(secondResult.getResponse().getStatus()).isEqualTo(
                    firstResult.getResponse().getStatus() == 201 ? 200 : 201);
            assertThat(response(firstResult)).isEqualTo(response(secondResult));
            assertThat(count(sid)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private UUID registeredCall() throws Exception {
        return UUID.fromString(response(register(TOKEN_A, body(newSid(), ACCOUNT, NUMBER_A))
                .andExpect(status().isCreated()).andReturn()).get("callId").asText());
    }

    private ResultActions update(UUID id, String token, String payload) throws Exception {
        return mockMvc.perform(patch(ENDPOINT + "/" + id).header("Authorization", "Bearer " + token)
                .contentType("application/json").content(payload));
    }

    @Test
    void callbacksAreOrderedScopedAndSurviveArchiving() throws Exception {
        UUID id = registeredCall();
        jdbc.update("UPDATE voice_agent_platform.agents SET status = 'ARCHIVED' WHERE id = ?", AGENT_A);
        entityManager.clear();
        register(TOKEN_A, body(newSid(), ACCOUNT, NUMBER_A)).andExpect(status().isForbidden());
        String connected = """
                {"status":"CONNECTED","answeredAt":"2026-01-01T00:00:01Z","providerSequence":2,
                 "metadata":{"twilioAccountSid":"spoof","language":"en"}}
                """;
        for (int retry = 0; retry < 2; retry++) {
            update(id, TOKEN_A, connected).andExpect(status().isOk())
                    .andExpect(jsonPath("$.metadata.twilioAccountSid").value(ACCOUNT))
                    .andExpect(jsonPath("$.metadata.language").value("en"));
        }
        update(id, TOKEN_A, "{\"status\":\"FAILED\",\"providerSequence\":1}")
                .andExpect(jsonPath("$.status").value("CONNECTED"));
        update(id, TOKEN_A, "{\"status\":\"RINGING\"}").andExpect(jsonPath("$.status").value("CONNECTED"));
        update(id, TOKEN_A, "{\"status\":\"COMPLETED\",\"endedAt\":\"2026-01-01T00:00:08Z\",\"durationSeconds\":7}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.answeredAt").exists());
        update(id, TOKEN_A, "{\"status\":\"BUSY\",\"durationSeconds\":0}")
                .andExpect(jsonPath("$.status").value("COMPLETED")).andExpect(jsonPath("$.durationSeconds").value(7));
        update(id, TOKEN_A, "{\"outcome\":\"done\"}").andExpect(jsonPath("$.outcome").value("done"));
        for (String token : new String[]{TOKEN_B, TOKEN_C, TOKEN_STALE}) {
            update(id, token, "{}").andExpect(status().isNotFound());
        }
        update(id, "invalid", "{}").andExpect(status().isUnauthorized());
        update(id, TOKEN_A, "{\"durationSeconds\":-1}").andExpect(status().isBadRequest());
        update(id, TOKEN_A, "{\"endedAt\":\"2025-12-31T00:00:00Z\"}").andExpect(status().isBadRequest());
        jdbc.update("UPDATE voice_agent_platform.call_logs SET deleted_at = now() WHERE id = ?", id);
        entityManager.clear();
        update(id, TOKEN_A, "{}").andExpect(status().isNotFound());
    }

    @Test
    void attachesSidOnceAndEnforcesPublishedAgent() throws Exception {
        UUID id = registeredCall();
        String other = newSid();
        register(TOKEN_A, body(other, ACCOUNT, NUMBER_A)).andExpect(status().isCreated());
        jdbc.update("UPDATE voice_agent_platform.call_logs SET call_sid = null WHERE id = ?", id);
        jdbc.update("UPDATE voice_agent_platform.agents SET status = 'DRAFT' WHERE id = ?", AGENT_A);
        entityManager.clear();
        register(TOKEN_A, body(newSid(), ACCOUNT, NUMBER_A)).andExpect(status().isForbidden());
        update(id, TOKEN_A, "{\"callSid\":\"" + other + "\"}").andExpect(status().isConflict());
        String assigned = newSid();
        update(id, TOKEN_A, "{\"callSid\":\"" + assigned + "\",\"status\":\"NO_ANSWER\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.callSid").value(assigned));
        update(id, TOKEN_A, "{\"callSid\":\"" + newSid() + "\"}").andExpect(status().isConflict());
    }

    private ResultActions ingest(UUID id, String path, String token, String payload) throws Exception {
        return mockMvc.perform(put(ENDPOINT + "/" + id + "/" + path).header("Authorization", "Bearer " + token)
                .contentType("application/json").content(payload));
    }

    private void verifyChildAccess(UUID id, String path, String payload) throws Exception {
        ingest(id, path, "invalid", payload).andExpect(status().isUnauthorized());
        ingest(id, path, TOKEN_B, payload).andExpect(status().isNotFound());
        ingest(id, path, TOKEN_C, payload).andExpect(status().isNotFound());
        jdbc.update("UPDATE voice_agent_platform.call_logs SET deleted_at = now() WHERE id = ?", id);
        entityManager.clear();
        ingest(id, path, TOKEN_A, payload).andExpect(status().isNotFound());
    }

    @Test
    void turnsFillGapsPreserveInterruptionsAndRecalculateMetrics() throws Exception {
        UUID id = registeredCall();
        String payload = "{\"userText\":\"Hi\",\"routeMs\":0,\"responseSeconds\":0.5}";
        ingest(id, "turns/1", TOKEN_A, payload).andExpect(status().isCreated());
        ingest(id, "turns/1", TOKEN_A, "{\"agentText\":\"Hello\",\"interrupted\":true,\"routeMs\":10}")
                .andExpect(status().isOk());
        ingest(id, "turns/1", TOKEN_A, payload).andExpect(status().isOk())
                .andExpect(jsonPath("$.agentText").value("Hello")).andExpect(jsonPath("$.interrupted").value(true));
        ingest(id, "turns/2", TOKEN_A, "{\"routeMs\":30,\"responseSeconds\":1.5}").andExpect(status().isCreated());
        entityManager.flush();
        entityManager.clear();
        var call = callLogRepository.findById(id).orElseThrow();
        assertThat(call.getTurnCount()).isEqualTo(2);
        assertThat(call.getAvgResponseSeconds()).isEqualByComparingTo("1");
        assertThat(call.getAvgRouteMs()).isEqualByComparingTo("20");
        ingest(id, "turns/1", TOKEN_A, "{\"userText\":\"different\"}").andExpect(status().isConflict());
        ingest(id, "turns/0", TOKEN_A, payload).andExpect(status().isBadRequest());
        ingest(id, "turns/3", TOKEN_A, "{\"routeMs\":-1}").andExpect(status().isBadRequest());
        verifyChildAccess(id, "turns/1", payload);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentTurnsRollUpOncePerIndex() throws Exception {
        UUID id = registeredCall();
        var pool = Executors.newFixedThreadPool(3);
        try {
            var start = new java.util.concurrent.CyclicBarrier(3);
            var jobs = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
            for (int index : new int[]{1, 1, 2}) {
                jobs.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return ingest(id, "turns/" + index, TOKEN_A, "{\"routeMs\":" + index + "}")
                            .andReturn().getResponse().getStatus();
                }));
            }
            var codes = new java.util.ArrayList<Integer>();
            for (var job : jobs) codes.add(job.get(30, TimeUnit.SECONDS));
            assertThat(codes).containsExactlyInAnyOrder(201, 200, 201);
            CallLog saved = callLogRepository.findById(id).orElseThrow();
            assertThat(saved.getTurnCount()).isEqualTo(2);
            assertThat(saved.getAvgRouteMs()).isEqualByComparingTo("1.5");
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void transcriptRetriesAreImmutableAndLateLinesStayOrdered() throws Exception {
        UUID id = registeredCall();
        update(id, TOKEN_A, "{\"status\":\"COMPLETED\"}").andExpect(status().isOk());
        String path = "transcript-lines/2";
        String payload = "{\"role\":\"AGENT\",\"content\":\"Hi\",\"offsetMs\":120}";
        var first = ingest(id, path, TOKEN_A, payload).andExpect(status().isCreated()).andReturn();
        ingest(id, path, TOKEN_A, payload).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(response(first).get("id").asText()));
        ingest(id, "transcript-lines/1", TOKEN_A, "{\"role\":\"USER\",\"content\":\"Hello\"}")
                .andExpect(status().isCreated());
        assertThat(jdbc.queryForList("SELECT content FROM voice_agent_platform.call_transcript_lines WHERE call_id = ? ORDER BY seq",
                String.class, id)).containsExactly("Hello", "Hi");
        ingest(id, path, TOKEN_A, payload.replace("Hi", "Different")).andExpect(status().isConflict());
        ingest(id, path, TOKEN_A, payload.replace("AGENT", "USER")).andExpect(status().isConflict());
        ingest(id, path, TOKEN_A, payload.replace("120", "130")).andExpect(status().isConflict());
        ingest(id, path, TOKEN_A, payload.replace("120", "-1")).andExpect(status().isBadRequest());
        ingest(id, path, TOKEN_A, payload.replace("Hi", " ")).andExpect(status().isBadRequest());
        ingest(id, path, TOKEN_A, payload.replace("AGENT", "UNKNOWN")).andExpect(status().isBadRequest());
        ingest(id, "transcript-lines/0", TOKEN_A, payload).andExpect(status().isBadRequest());
        verifyChildAccess(id, path, payload);
    }

    private String storageRoot(UUID id) {
        return "tenants/" + TENANT_A + "/agents/" + AGENT_A + "/calls/" + id + "/";
    }

    private String recordingBody(UUID id, String sid) {
        return """
                {"storageBucket":"private-calls","storageKey":"%srecordings/%s.wav",
                 "contentType":"audio/wav","sizeBytes":400,"durationSeconds":2.5,"status":"AVAILABLE"}
                """.formatted(storageRoot(id), sid);
    }

    @Test
    void validatesBothStorageReferencesAndPreservesAvailableRecordings() throws Exception {
        UUID id = registeredCall();
        String sid = "RE" + "b".repeat(32);
        String path = "recordings/" + sid;
        String body = recordingBody(id, sid);
        ingest(id, path, TOKEN_A, "{\"status\":\"AVAILABLE\"}").andExpect(status().isBadRequest());
        ingest(id, path, TOKEN_A, body.replace("private-calls", "wrong")).andExpect(status().isBadRequest());
        ingest(id, path, TOKEN_A, body.replace("400", "-1")).andExpect(status().isBadRequest());
        ingest(id, path, TOKEN_A, body.replace("2.5", "-1")).andExpect(status().isBadRequest());
        ingest(id, path, TOKEN_A, recordingBody(UUID.randomUUID(), sid)).andExpect(status().isBadRequest());
        ingest(id, path, TOKEN_A, "{\"status\":\"PENDING\"}").andExpect(status().isCreated());
        var result = ingest(id, path, TOKEN_A, body).andExpect(status().isOk()).andReturn();
        ingest(id, path, TOKEN_A, body).andExpect(status().isOk())
                .andExpect(jsonPath("$.recordingId").value(response(result).get("recordingId").asText()));
        ingest(id, path, TOKEN_A, "{\"status\":\"FAILED\"}").andExpect(jsonPath("$.status").value("AVAILABLE"));
        String second = "RE" + "d".repeat(32);
        ingest(id, "recordings/" + second, TOKEN_A, recordingBody(id, second)).andExpect(status().isCreated());
        UUID another = registeredCall();
        ingest(another, path, TOKEN_A, recordingBody(another, sid)).andExpect(status().isConflict());

        String json = "{\"callJsonBucket\":\"private-calls\",\"callJsonStorageKey\":\"" + storageRoot(id) + "call.json\"}";
        update(id, TOKEN_A, json).andExpect(status().isOk()).andExpect(jsonPath("$.callJsonStorageKey").value(storageRoot(id) + "call.json"));
        update(another, TOKEN_A, json).andExpect(status().isBadRequest());
        update(id, TOKEN_A, json.replace("private-calls", "wrong")).andExpect(status().isBadRequest());
        jdbc.update("UPDATE voice_agent_platform.call_recordings SET deleted_at = now() WHERE recording_sid = ?", sid);
        entityManager.clear();
        ingest(id, path, TOKEN_A, body).andExpect(status().isNotFound());
        verifyChildAccess(id, "recordings/" + second, recordingBody(id, second));
    }

    @Autowired private com.calling.agent_server.user.repository.UserRepository users;

    @Test
    void tenantAndSuperAdminHistoryIsScopedAndSoftDeleted() throws Exception {
        UUID id = registeredCall();
        String sid = "RE" + "a".repeat(32);
        var result = ingest(id, "recordings/" + sid, TOKEN_A, recordingBody(id, sid)).andReturn();
        String rid = response(result).get("recordingId").asText();
        ingest(id, "transcript-lines/1", TOKEN_A, "{\"role\":\"USER\",\"content\":\"hello\"}");
        ingest(id, "turns/1", TOKEN_A, "{\"responseSeconds\":1}");
        update(id, TOKEN_A, "{\"status\":\"COMPLETED\",\"durationSeconds\":4}");
        entityManager.flush();
        String root = "Bearer " + jwtService.generateToken(users.saveAndFlush(User.createSuperAdmin(
                "Root", UUID.randomUUID() + "@test.example", "unused")));
        String admin = "Bearer " + jwtService.generateToken(users.findById(USER_A).orElseThrow());
        String other = "Bearer " + jwtService.generateToken(users.findById(USER_B).orElseThrow());
        String base = "/api/v1/calls";
        String global = "/api/v1/admin/tenants/" + TENANT_A + "/calls";
        for (String suffix : new String[]{"", "/summary", "/recordings", "/" + id, "/" + id + "/turns",
                "/" + id + "/transcript-lines", "/" + id + "/transcript/download", "/" + id + "/recordings"}) {
            mockMvc.perform(get(base + suffix).header("Authorization",admin)).andExpect(status().isOk());
            mockMvc.perform(get(global + suffix).header("Authorization",root)).andExpect(status().isOk());
            mockMvc.perform(get(global + suffix).header("Authorization",admin)).andExpect(status().isForbidden());
        }
        mockMvc.perform(get(base).param("size","1").param("agentId",AGENT_A.toString()).param("search","anonymous")
                .param("fromDate","2026-01-01").param("toDate","2026-01-01").param("direction","INBOUND")
                .param("status","COMPLETED").header("Authorization",admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mockMvc.perform(get(base).param("size","101").header("Authorization",admin)).andExpect(status().isBadRequest());
        mockMvc.perform(get(base+"/summary").header("Authorization",admin)).andExpect(jsonPath("$.totalDurationSeconds").value(4));
        String path = base+"/"+id+"/recordings/"+rid;
        mockMvc.perform(get(path+"/playback").header("Authorization",other)).andExpect(status().isNotFound());
        mockMvc.perform(get(path+"/playback").header("Authorization",admin)).andExpect(status().isServiceUnavailable());
        mockMvc.perform(get(global.replace(TENANT_A.toString(),TENANT_B.toString())+"/"+id).header("Authorization",root))
                .andExpect(status().isNotFound());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(path)
                .header("Authorization",admin)).andExpect(status().isNoContent());
        mockMvc.perform(get(path+"/playback").header("Authorization",admin)).andExpect(status().isNotFound());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(base+"/"+id)
                .header("Authorization",admin)).andExpect(status().isNoContent());
        entityManager.flush();
        mockMvc.perform(get(base+"/"+id+"/turns").header("Authorization",admin)).andExpect(status().isNotFound());
        mockMvc.perform(get(base+"/summary").header("Authorization",admin)).andExpect(jsonPath("$.totalCalls").value(0));
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private com.calling.agent_server.call.service.CallObjectStore objects;

    @Test
    void signsOnlyAuthorizedAvailableRecordings() throws Exception {
        UUID id = registeredCall();
        String sid = "RE" + "9".repeat(32);
        String rid = response(ingest(id, "recordings/" + sid, TOKEN_A, recordingBody(id,sid))
                .andExpect(status().isCreated()).andReturn()).get("recordingId").asText();
        String url = "/api/v1/calls/" + id + "/recordings/" + rid + "/playback";
        String key = storageRoot(id) + "recordings/" + sid + ".wav";
        var admin = "Bearer " + jwtService.generateToken(users.findById(USER_A).orElseThrow());
        try (var store = new com.calling.agent_server.call.service.CallObjectStore(
                "https://storage.example.test/storage/v1/s3", "us-east-1", "test-access", "test-secret", 60)) {
            org.mockito.Mockito.doReturn(store.playbackUrl("private-calls", key)).when(objects)
                    .playbackUrl("private-calls", key);
            org.mockito.Mockito.doReturn(60).when(objects).ttl();
            var result = mockMvc.perform(get(url).header("Authorization",admin)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.expiresIn").value(60)).andReturn();
            String signed = response(result).path("url").asString();
            assertThat(signed).startsWith("https://storage.example.test/storage/v1/s3/private-calls/" + key + "?")
                    .contains("X-Amz-Signature=", "X-Amz-Expires=60").doesNotContain("test-secret");
            mockMvc.perform(get(url.replace(id.toString(),registeredCall().toString())).header("Authorization",admin))
                    .andExpect(status().isNotFound());
            org.mockito.Mockito.verify(objects).playbackUrl("private-calls", key);
        }
    }

    @Test
    void archiveFallbackChecksOwnershipAndFiltersNonSpokenLines() throws Exception {
        UUID id = registeredCall();
        String key = storageRoot(id) + "call.json";
        update(id, TOKEN_A, """
                {"callJsonBucket":"private-calls","callJsonStorageKey":"%s"}
                """.formatted(key)).andExpect(status().isOk());
        var archive = JSON.readTree("""
                {"tenantId":"%s","agentId":"%s","callId":"%s","transcript":[
                    {"role":"user","text":"Hello"},{"role":"assistant","text":"Welcome"},
                    {"role":"assistant","source":"clip","text":"intro"},{"role":"user","ignored":true,"text":"noise"}]}
                """.formatted(TENANT_A, AGENT_A, id));
        org.mockito.Mockito.doReturn(archive).when(objects).readArchive("private-calls", key);
        String path = "/api/v1/calls/" + id + "/transcript/download";
        String admin = "Bearer " + jwtService.generateToken(users.findById(USER_A).orElseThrow());
        String other = "Bearer " + jwtService.generateToken(users.findById(USER_B).orElseThrow());
        mockMvc.perform(get(path).header("Authorization",other)).andExpect(status().isNotFound());
        var download = mockMvc.perform(get(path).header("Authorization",admin)).andExpect(status().isOk()).andReturn();
        assertThat(download.getResponse().getContentAsString().lines().toList()).containsExactly("USER: Hello", "AGENT: Welcome");
        org.mockito.Mockito.verify(objects).readArchive("private-calls", key);
        org.mockito.Mockito.doReturn(JSON.readTree("{}")).when(objects).readArchive("private-calls", key);
        mockMvc.perform(get(path).header("Authorization",admin)).andExpect(status().isBadGateway());
    }

    private void createTenant(UUID tenantId, UUID userId) {
        jdbc.update("""
                INSERT INTO voice_agent_platform.tenants (id, business_name, status)
                VALUES (?, 'Internal API Test', 'ACTIVE')
                """, tenantId);
        jdbc.update("""
                INSERT INTO voice_agent_platform.users (id, tenant_id, full_name, email, password_hash, role)
                VALUES (?, ?, 'Internal API Test', ?, 'test-password-hash', 'TENANT_ADMIN')
                """, userId, tenantId, userId + "@example.test");
    }

    private void createAgent(UUID agentId, UUID tenantId, UUID userId) {
        jdbc.update("""
                INSERT INTO voice_agent_platform.agents (id, tenant_id, title, system_prompt, opening_message, created_by, status)
                VALUES (?, ?, 'Internal API Test', 'Test instructions', 'Hello', ?, 'PUBLISHED')
                """, agentId, tenantId, userId);
    }

    private String body(String sid, String account, String number) {
        return """
                {"callSid":"%s","direction":"INBOUND","twilioAccountSid":"%s",
                 "fromNumber":"anonymous","toNumber":"%s","startedAt":"%s"}
                """.formatted(sid, account, number, STARTED_AT);
    }

    private String newSid() {
        return "CA" + UUID.randomUUID().toString().replace("-", "");
    }

    private ResultActions register(String token, String body) throws Exception {
        return mockMvc.perform(post(ENDPOINT).header("Authorization", "Bearer " + token)
                .contentType("application/json").content(body));
    }

    private ResultActions lookup(String token, String sid) throws Exception {
        return mockMvc.perform(get(ENDPOINT + "/by-sid/{callSid}", sid)
                .header("Authorization", "Bearer " + token));
    }

    private int count(String sid) {
        return jdbc.queryForObject("SELECT count(*) FROM voice_agent_platform.call_logs WHERE call_sid = ?",
                Integer.class, sid);
    }

    private JsonNode response(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString());
    }
}
