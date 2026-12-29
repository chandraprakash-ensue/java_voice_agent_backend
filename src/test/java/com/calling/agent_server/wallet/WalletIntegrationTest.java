package com.calling.agent_server.wallet;

import com.calling.agent_server.auth.service.JwtService;
import com.calling.agent_server.call.repository.CallLogRepository;
import com.calling.agent_server.call.service.OutboundDispatcher;
import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import com.calling.agent_server.support.CallFixtures;
import org.springframework.context.annotation.Import;
import jakarta.persistence.EntityManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "JAVA_DISPATCH_TOKEN=wallet-test-dispatch-token-0123456789")
@AutoConfigureMockMvc
@Import(CallFixtures.class)
class WalletIntegrationTest extends PostgresIntegrationTest {
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID AGENT = UUID.randomUUID();
    private static final String WORKER_TOKEN = "wallet-test-worker-token-012345678901";
    private static final String CREDIT = "/api/v1/admin/tenants/" + TENANT + "/wallet/credits";
    private static final String WALLET = "/api/v1/wallet";
    private static final String SETTINGS = "/api/v1/admin/wallet/settings";
    private static final String PRICING = "/api/v1/admin/tenants/" + TENANT + "/wallet/pricing";

    @Autowired private MockMvc mvc;
    @Autowired private CallFixtures fixtures;
    @Autowired private EntityManager entities;
    @Autowired private TransactionTemplate transaction;
    @Autowired private UserRepository users;
    @Autowired private JwtService jwt;
    @Autowired private CallLogRepository calls;
    @MockitoBean private OutboundDispatcher dispatcher;

    private final UUID otherTenant = UUID.randomUUID();
    private String admin;
    private String other;
    private String root;
    private UUID rootId;

    @DynamicPropertySource
    static void routes(DynamicPropertyRegistry registry) {
        registry.add("app.internal.workers[0].id", () -> "wallet-worker");
        registry.add("app.internal.workers[0].token", () -> WORKER_TOKEN);
        registry.add("app.outbound.routes[0].tenant-id", TENANT::toString);
        registry.add("app.outbound.routes[0].agent-id", AGENT::toString);
        registry.add("app.outbound.routes[0].worker-id", () -> "wallet-worker");
        registry.add("app.outbound.routes[0].caller-number", () -> "+12025550100");
        registry.add("app.outbound.routes[0].worker-url", () -> "http://127.0.0.1:1");
    }

    @BeforeEach
    void setup() throws Exception {
        User owner = fixtures.createOwner(TENANT, "Admin");
        admin = bearer(owner);
        other = bearer(fixtures.createOwner(otherTenant, "Admin"));
        User superAdmin = users.saveAndFlush(User.createSuperAdmin("Root", UUID.randomUUID() + "@example.test", "unused"));
        rootId = superAdmin.getId();
        root = bearer(superAdmin);
        settings(root, true, "INR", 101, 60).andExpect(status().isOk());
        fixtures.createAgent(AGENT, owner, "Agent");
        fixtures.provision(AGENT, "test", "wallet_agent", "wallet-worker");
    }

    @AfterEach
    void cleanup() {
        transaction.executeWithoutResult(status -> {
            entities.createQuery("delete from TenantPricing p where p.tenantId = :tenant")
                    .setParameter("tenant", TENANT).executeUpdate();
            entities.createQuery("""
                    update WalletSettings s set s.enabled = false, s.currency = null, s.ratePerMinuteMinor = null,
                        s.maxCallSeconds = 300, s.updatedBy = null where s.singleton = true
                    """).executeUpdate();
            entities.createQuery("delete from WalletTransaction e where e.wallet.tenantId = :tenant")
                    .setParameter("tenant", TENANT).executeUpdate();
            entities.createQuery("delete from WalletHold h where h.wallet.tenantId = :tenant")
                    .setParameter("tenant", TENANT).executeUpdate();
            entities.createQuery("delete from Wallet w where w.tenantId = :tenant")
                    .setParameter("tenant", TENANT).executeUpdate();
            fixtures.removeTenants(List.of(TENANT, otherTenant));
            users.deleteById(rootId);
        });
    }

    @Test
    void onlySuperAdminsCanChangeSettingsAndFundingLocksCurrency() throws Exception {
        settings(admin, true, "INR", 200, 60).andExpect(status().isForbidden());
        mvc.perform(get(SETTINGS).header("Authorization", admin)).andExpect(status().isForbidden());
        settings(root, true, "ZZZ", 200, 60).andExpect(status().isBadRequest());
        settings(root, true, "INR", 0, 60).andExpect(status().isBadRequest());
        settings(root, true, "INR", 100, 14401).andExpect(status().isBadRequest());
        credit(root, "fund", 1000).andExpect(status().isOk());
        settings(root, true, "USD", 100, 60).andExpect(status().isConflict());
        mvc.perform(get(SETTINGS).header("Authorization", root)).andExpect(status().isOk())
                .andExpect(jsonPath("$.currencyLocked").value(true)).andExpect(jsonPath("$.currency").value("INR"));
    }

    @Test
    void tenantOverridesRespectIsolationAndOpenHoldsKeepTheirOriginalTerms() throws Exception {
        credit(root, "fund", 1000).andExpect(status().isOk());
        UUID original = reserve("first");
        var body = "{\"ratePerMinuteMinor\":200,\"maxCallSeconds\":90}";
        mvc.perform(put(PRICING).header("Authorization", admin).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        mvc.perform(put(PRICING).header("Authorization", root).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.overridden").value(true));
        balance(admin).andExpect(jsonPath("$.maxCallCostMinor").value(300));
        balance(other).andExpect(jsonPath("$.maxCallCostMinor").value(101));
        UUID next = reserve("second");
        assertThat(calls.findPendingOutbound()).anyMatch(c -> c.getId().equals(next) && c.getMaxDurationSeconds() == 90);
        settings(root, true, "INR", 400, 60).andExpect(status().isOk());
        mvc.perform(delete(PRICING).header("Authorization", root)).andExpect(status().isOk())
                .andExpect(jsonPath("$.overridden").value(false)).andExpect(jsonPath("$.ratePerMinuteMinor").value(400));
        update(original, "{\"status\":\"COMPLETED\",\"durationSeconds\":60}");
        update(next, "{\"status\":\"COMPLETED\",\"durationSeconds\":60}");
        balance(admin).andExpect(jsonPath("$.balanceMinor").value(699)).andExpect(jsonPath("$.reservedMinor").value(0));
    }

    @Test
    void disabledBillingStillSettlesExistingReservations() throws Exception {
        credit(root, "fund", 1000).andExpect(status().isOk());
        UUID id = reserve("billed");
        settings(root, false, "INR", 101, 60).andExpect(status().isOk());
        credit(root, "more", 100).andExpect(status().isServiceUnavailable());
        UUID free = reserve("free");
        assertThat(calls.findPendingOutbound()).anyMatch(c -> c.getId().equals(free) && c.getMaxDurationSeconds() == null);
        update(id, "{\"status\":\"COMPLETED\",\"durationSeconds\":60}");
        balance(admin).andExpect(jsonPath("$.balanceMinor").value(899)).andExpect(jsonPath("$.reservedMinor").value(0));
    }

    private ResultActions settings(String token, boolean enabled, String currency, int rate, int seconds) throws Exception {
        return mvc.perform(put(SETTINGS).header("Authorization", token).contentType("application/json").content("""
                {"enabled":%s,"currency":"%s","ratePerMinuteMinor":%d,"maxCallSeconds":%d}
                """.formatted(enabled, currency, rate, seconds)));
    }

    @Test
    void creditIsIdempotentAndRestrictedToSuperAdmins() throws Exception {
        credit(admin, "fund", 1000).andExpect(status().isForbidden());
        credit(root, "fund", 0).andExpect(status().isBadRequest());
        mvc.perform(post(CREDIT).header("Authorization", root).header("Idempotency-Key", "fraction")
                .contentType("application/json").content("{\"amountMinor\":1.5}")).andExpect(status().isBadRequest());
        credit(root, "fund", 1000).andExpect(status().isOk()).andExpect(jsonPath("$.availableMinor").value(1000));
        credit(root, "fund", 1000).andExpect(status().isOk()).andExpect(jsonPath("$.balanceMinor").value(1000));
        credit(root, "fund", 2000).andExpect(status().isConflict());
        balance(other).andExpect(jsonPath("$.balanceMinor").value(0));
        mvc.perform(get(WALLET + "/transactions").header("Authorization", other))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get(WALLET).header("Authorization", root)).andExpect(status().isForbidden());
        mvc.perform(get(WALLET)).andExpect(status().isUnauthorized());
    }

    @Test
    void insufficientFundsRollBackTheEntireReservation() throws Exception {
        credit(root, "fund", 100).andExpect(status().isOk());
        dial("test").andExpect(status().isPaymentRequired());
        assertThat(calls.countByTenant_Id(TENANT)).isZero();
        balance(admin).andExpect(jsonPath("$.reservedMinor").value(0));
    }

    @Test
    void repeatDialAndTerminalCallbacksSettleOnlyOnce() throws Exception {
        credit(root, "fund", 1000).andExpect(status().isOk());
        UUID id = reserve("test");
        assertThat(reserve("test")).isEqualTo(id);
        assertThat(calls.findPendingOutbound()).anyMatch(c -> c.getId().equals(id) && c.getMaxDurationSeconds() == 60);
        balance(admin).andExpect(jsonPath("$.availableMinor").value(899));
        mvc.perform(delete("/api/v1/calls/" + id).header("Authorization", admin)).andExpect(status().isConflict());
        update(id, "{\"status\":\"COMPLETED\"}");
        balance(admin).andExpect(jsonPath("$.reservedMinor").value(101));
        update(id, "{\"status\":\"COMPLETED\",\"durationSeconds\":38}");
        update(id, "{\"status\":\"COMPLETED\",\"durationSeconds\":38}");
        balance(admin).andExpect(jsonPath("$.balanceMinor").value(936)).andExpect(jsonPath("$.reservedMinor").value(0));
        mvc.perform(get(WALLET + "/transactions").header("Authorization", admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.content[?(@.kind=='CHARGE')].amountMinor").value(64))
                .andExpect(jsonPath("$.content[?(@.kind=='RELEASE')].amountMinor").value(37));
    }

    @Test
    void unansweredCallsReleaseTheHoldAndChargesAreCapped() throws Exception {
        credit(root, "fund", 101).andExpect(status().isOk());
        UUID first = reserve("first");
        update(first, "{\"status\":\"NO_ANSWER\"}");
        balance(admin).andExpect(jsonPath("$.availableMinor").value(101));
        UUID second = reserve("second");
        update(second, "{\"status\":\"COMPLETED\",\"durationSeconds\":99}");
        balance(admin).andExpect(jsonPath("$.availableMinor").value(0));
    }

    @Test
    void concurrentCallsCannotSpendTheSameFunds() throws Exception {
        credit(root, "fund", 101).andExpect(status().isOk());
        var gate = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> { gate.await(); return dial("first").andReturn().getResponse().getStatus(); });
            var second = executor.submit(() -> { gate.await(); return dial("second").andReturn().getResponse().getStatus(); });
            gate.countDown();
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(202, 402);
            balance(admin).andExpect(jsonPath("$.reservedMinor").value(101));
        } finally {
            executor.shutdownNow();
        }
    }

    private String bearer(User user) {
        return "Bearer " + jwt.generateToken(user);
    }

    private ResultActions credit(String token, String key, long amount) throws Exception {
        return mvc.perform(post(CREDIT).header("Authorization", token).header("Idempotency-Key", key)
                .contentType("application/json").content("{\"amountMinor\":" + amount + "}"));
    }

    private ResultActions balance(String token) throws Exception {
        return mvc.perform(get(WALLET).header("Authorization", token)).andExpect(status().isOk());
    }

    private ResultActions dial(String key) throws Exception {
        return mvc.perform(post("/api/v1/calls").header("Authorization", admin).header("Idempotency-Key", key)
                .contentType("application/json").content("""
                        {"agentId":"%s","toNumber":"+12025550101"}
                        """.formatted(AGENT)));
    }

    private UUID reserve(String key) throws Exception {
        var result = dial(key).andExpect(status().isAccepted()).andReturn();
        return UUID.fromString(JsonMapper.builder().build().readTree(result.getResponse().getContentAsString())
                .path("callId").asString());
    }

    private void update(UUID id, String payload) throws Exception {
        mvc.perform(patch("/api/v1/internal/calls/" + id).header("Authorization", "Bearer " + WORKER_TOKEN)
                .contentType("application/json").content(payload)).andExpect(status().isOk());
    }
}
