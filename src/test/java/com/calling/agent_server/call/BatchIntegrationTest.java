package com.calling.agent_server.call;

import com.calling.agent_server.auth.service.JwtService;
import com.calling.agent_server.call.service.*;
import com.calling.agent_server.call.repository.CallLogRepository;
import com.calling.agent_server.support.CallFixtures;
import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.repository.UserRepository;
import com.calling.agent_server.wallet.entity.Wallet;
import com.calling.agent_server.wallet.repository.WalletRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"app.outbound.bulk-enabled=true", "app.outbound.batch-interval-ms=3600000",
        "JAVA_DISPATCH_TOKEN=batch-test-dispatch-token-0123456789"})
@AutoConfigureMockMvc
@Import(CallFixtures.class)
class BatchIntegrationTest extends PostgresIntegrationTest {
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID AGENT = UUID.randomUUID();
    private static final String TOKEN = "batch-test-worker-token-012345678901";
    private static final String URL = "/api/v1/call-batches";
    private static final String PAYLOAD = """
            {"agentId":"%s","currency":"USD","maxSpendMinor":250,"expectedRatePerMinuteMinor":20,
             "expectedMaxCallSeconds":300,"targets":[{"toNumber":"+12025550101"},{"toNumber":"+12025550102"}]}
            """.formatted(AGENT);
    @Autowired MockMvc mvc;
    @Autowired CallFixtures fixtures;
    @Autowired JwtService jwt;
    @Autowired TransactionTemplate transaction;
    @Autowired WalletRepository wallets;
    @Autowired UserRepository users;
    @Autowired CallLogRepository calls;
    @Autowired BatchScheduler scheduler;
    @Autowired DispatchClaims claims;
    @MockitoBean OutboundDispatcher dispatcher;
    private String owner, other, root;
    private final JsonMapper json = JsonMapper.builder().build();

    @DynamicPropertySource
    static void routes(DynamicPropertyRegistry registry) {
        registry.add("app.internal.workers[0].id", () -> "batch-worker");
        registry.add("app.internal.workers[0].token", () -> TOKEN);
        registry.add("app.outbound.routes[0].tenant-id", TENANT::toString);
        registry.add("app.outbound.routes[0].agent-id", AGENT::toString);
        registry.add("app.outbound.routes[0].worker-id", () -> "batch-worker");
        registry.add("app.outbound.routes[0].caller-number", () -> "+12025550100");
        registry.add("app.outbound.routes[0].worker-url", () -> "http://127.0.0.1:1");
    }

    @BeforeEach
    void setup() {
        var user = fixtures.createOwner(TENANT, "Owner");
        owner = "Bearer " + jwt.generateToken(user);
        other = "Bearer " + jwt.generateToken(fixtures.createOwner(UUID.randomUUID(), "Other"));
        root = "Bearer " + jwt.generateToken(users.saveAndFlush(User.createSuperAdmin("Root", UUID.randomUUID() + "@example.test", "unused")));
        fixtures.createAgent(AGENT, user, "Agent");
        fixtures.provision(AGENT, "test", "provider", "batch-worker");
        transaction.executeWithoutResult(tx -> {
            var wallet = new Wallet(user.getTenant(), "USD");
            wallet.credit(500);
            wallets.save(wallet);
        });
    }

    @Autowired jakarta.persistence.EntityManager entities;

    @AfterEach
    void cleanup() {
        transaction.executeWithoutResult(tx -> {
            for (String entity : new String[]{"WorkerCapacity", "OutboundBatchItem", "OutboundBatch", "WalletTransaction",
                    "WalletHold", "Wallet", "CallLog", "Agent", "User", "Tenant"}) {
                entities.createQuery("delete from " + entity).executeUpdate();
            }
        });
    }

    private ResultActions create(String key, String payload) throws Exception {
        return mvc.perform(post(URL).header("Authorization", owner).header("Idempotency-Key", key)
                .contentType("application/json").content(payload));
    }

    private String batch(String key, String payload) throws Exception {
        var response = create(key, payload).andExpect(status().isAccepted()).andReturn();
        return URL + "/" + json.readTree(response.getResponse().getContentAsString()).path("batchId").asText();
    }

    private ResultActions read(String url, String token) throws Exception {
        return mvc.perform(get(url).header("Authorization", token));
    }

    private ResultActions update(UUID call, String body) throws Exception {
        return mvc.perform(patch("/api/v1/internal/calls/" + call).header("Authorization", "Bearer " + TOKEN)
                .contentType("application/json").content(body)).andExpect(status().isOk());
    }

    private UUID next() {
        scheduler.tick();
        var pending = calls.findPendingOutbound();
        assertThat(pending).hasSize(1);
        return pending.get(0).getId();
    }

    @Test
    void duplicateSubmissionIsTenantScopedAndDoesNotReserveBeforeAdmission() throws Exception {
        String url = batch("first", PAYLOAD);
        assertThat(batch("first", PAYLOAD)).isEqualTo(url);
        create("first", PAYLOAD.replace("250", "300")).andExpect(status().isConflict());
        create("other", PAYLOAD.replace("50102", "50101")).andExpect(status().isBadRequest());
        read(url, other).andExpect(status().isNotFound());
        read(url, root).andExpect(status().isForbidden());
        read("/api/v1/admin/tenants/" + TENANT + url.substring(7), root)
                .andExpect(status().isOk()).andExpect(jsonPath("$.waiting").value(2));
        read("/api/v1/wallet", owner).andExpect(jsonPath("$.reservedMinor").value(0));
        assertThat(calls.countByTenant_Id(TENANT)).isZero();
    }

    @Test
    void concurrentSchedulersAndCallbacksAdvanceOnceAndReconcileCosts() throws Exception {
        String url = batch("first", PAYLOAD);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var one = pool.submit(scheduler::tick);
            var two = pool.submit(scheduler::tick);
            one.get(15, TimeUnit.SECONDS);
            two.get(15, TimeUnit.SECONDS);
        } finally { pool.shutdownNow(); }
        var call = next();
        assertThat(calls.countByTenant_Id(TENANT)).isOne();
        var pending = calls.findPendingOutbound().get(0);
        var claim = claims.claim(pending);
        assertThat(claim).isNotNull();
        assertThat(claims.claim(pending)).isNull();
        claims.complete(pending, claim, true);
        mvc.perform(post("/api/v1/calls").header("Authorization", owner).header("Idempotency-Key", "direct")
                .contentType("application/json").content("{\"agentId\":\"" + AGENT + "\",\"toNumber\":\"+12025550103\"}"))
                .andExpect(status().isConflict());
        update(call, "{\"status\":\"COMPLETED\",\"durationSeconds\":38}");
        update(call, "{\"status\":\"COMPLETED\",\"durationSeconds\":38}");
        read(url, owner).andExpect(jsonPath("$.chargedMinor").value(13)).andExpect(jsonPath("$.heldMinor").value(0));
        var second = next();
        assertThat(second).isNotEqualTo(call);
        update(second, "{\"status\":\"NO_ANSWER\"}");
        read(url, owner).andExpect(jsonPath("$.status").value("COMPLETED")).andExpect(jsonPath("$.chargedMinor").value(13));
        read(url + "/items", owner).andExpect(jsonPath("$.content[1].chargedMinor").value(0));
        read("/api/v1/wallet", owner).andExpect(jsonPath("$.balanceMinor").value(487)).andExpect(jsonPath("$.reservedMinor").value(0));
    }

    @Test
    void missingDurationKeepsHoldUntilReconciledAndCancelStopsRemainingRows() throws Exception {
        String url = batch("first", PAYLOAD);
        var call = next();
        update(call, "{\"status\":\"COMPLETED\",\"providerSequence\":4}");
        scheduler.tick();
        var response = read(url, owner).andExpect(jsonPath("$.pauseReason").value("RECONCILIATION"))
                .andExpect(jsonPath("$.heldMinor").value(100)).andReturn();
        long version = json.readTree(response.getResponse().getContentAsString()).path("version").asLong();
        mvc.perform(post(url + "/cancel").header("Authorization", owner).contentType("application/json")
                .content("{\"version\":" + version + "}")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELING"));
        update(call, "{\"status\":\"COMPLETED\",\"providerSequence\":4,\"durationSeconds\":60}");
        read(url, owner).andExpect(jsonPath("$.status").value("CANCELED")).andExpect(jsonPath("$.chargedMinor").value(20))
                .andExpect(jsonPath("$.canceled").value(1));
        assertThat(calls.countByTenant_Id(TENANT)).isOne();
    }

    @Test
    void lowWalletPausesUntilExplicitResume() throws Exception {
        transaction.executeWithoutResult(tx -> entities.createQuery("update Wallet w set w.balanceMinor=100").executeUpdate());
        String url = batch("first", PAYLOAD);
        update(next(), "{\"status\":\"COMPLETED\",\"durationSeconds\":30}");
        scheduler.tick();
        var response = read(url, owner).andExpect(jsonPath("$.pauseReason").value("FUNDS"))
                .andExpect(jsonPath("$.chargedMinor").value(10)).andReturn();
        transaction.executeWithoutResult(tx -> wallets.findById(TENANT).orElseThrow().credit(100));
        scheduler.tick();
        assertThat(calls.countByTenant_Id(TENANT)).isOne();
        var body = (tools.jackson.databind.node.ObjectNode) json.readTree(read(url + "/terms", owner)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        body.put("version", json.readTree(response.getResponse().getContentAsString()).path("version").asLong());
        body.put("expectedRatePerMinuteMinor", body.remove("ratePerMinuteMinor").asLong());
        body.put("expectedMaxCallSeconds", body.remove("maxCallSeconds").asInt());
        mvc.perform(post(url + "/resume").header("Authorization", owner).contentType("application/json")
                .content(body.toString())).andExpect(status().isOk());
        update(next(), "{\"status\":\"BUSY\"}");
        read(url, owner).andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void lostCallbackFlagsReconciliationWithoutReleasingFunds() throws Exception {
        String url = batch("first", PAYLOAD);
        next();
        transaction.executeWithoutResult(tx -> entities.createQuery("update WalletHold h set h.createdAt=:old")
                .setParameter("old", java.time.Instant.now().minusSeconds(500)).executeUpdate());
        scheduler.tick();
        read(url, owner).andExpect(jsonPath("$.pauseReason").value("RECONCILIATION"))
                .andExpect(jsonPath("$.heldMinor").value(100)).andExpect(jsonPath("$.waiting").value(1));
        assertThat(calls.countByTenant_Id(TENANT)).isOne();
    }

    @Test
    void spendingLimitPausesBeforeAnotherHold() throws Exception {
        String url = batch("first", PAYLOAD.replace("250", "100"));
        update(next(), "{\"status\":\"COMPLETED\",\"durationSeconds\":1}");
        scheduler.tick();
        read(url, owner).andExpect(jsonPath("$.pauseReason").value("BUDGET"))
                .andExpect(jsonPath("$.remainingBudgetMinor").value(99)).andExpect(jsonPath("$.waiting").value(1));
        assertThat(calls.countByTenant_Id(TENANT)).isOne();
    }
}
