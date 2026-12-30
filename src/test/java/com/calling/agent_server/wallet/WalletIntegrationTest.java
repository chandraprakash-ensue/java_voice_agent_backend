package com.calling.agent_server.wallet;

import com.calling.agent_server.auth.service.JwtService;
import com.calling.agent_server.call.repository.CallLogRepository;
import com.calling.agent_server.call.service.OutboundDispatcher;
import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.repository.UserRepository;
import com.calling.agent_server.wallet.repository.WalletRepository;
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
    private static final String ADMIN_WALLET = "/api/v1/admin/tenants/" + TENANT + "/wallet";
    private static final String CREDIT = ADMIN_WALLET + "/credits";
    private static final String WALLET = "/api/v1/wallet";
    private static final String SETTINGS = "/api/v1/admin/wallet/settings";
    private static final String PRICING = ADMIN_WALLET + "/pricing";

    @Autowired private MockMvc mvc;
    @Autowired private CallFixtures fixtures;
    @Autowired private EntityManager entities;
    @Autowired private TransactionTemplate transaction;
    @Autowired private UserRepository users;
    @Autowired private JwtService jwt;
    @Autowired private CallLogRepository calls;
    @Autowired private WalletRepository wallets;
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
        fixtures.createAgent(AGENT, owner, "Agent");
        fixtures.provision(AGENT, "test", "wallet_agent", "wallet-worker");
    }

    @AfterEach
    void cleanup() {
        transaction.executeWithoutResult(status -> {
            entities.createQuery("delete from TenantPricing p where p.tenantId = :tenant")
                    .setParameter("tenant", TENANT).executeUpdate();
            entities.createQuery("""
                    update WalletSettings s set s.enabled = true, s.currency = 'USD', s.ratePerMinuteMinor = 20,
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
    void adminWalletReadsAreScopedAndIncludeEffectivePricingAndHolds() throws Exception {
        String unfunded = "/api/v1/admin/tenants/" + otherTenant + "/wallet";
        credit(root, "payment-1", 500).andExpect(status().isOk());
        mvc.perform(put(PRICING).header("Authorization", root).contentType("application/json")
                .content("{\"ratePerMinuteMinor\":35,\"maxCallSeconds\":120}")).andExpect(status().isOk());
        UUID call = reserve("priced");
        mvc.perform(get(ADMIN_WALLET).header("Authorization", root)).andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceMinor").value(500))
                .andExpect(jsonPath("$.availableMinor").value(430))
                .andExpect(jsonPath("$.reservedMinor").value(70))
                .andExpect(jsonPath("$.ratePerMinuteMinor").value(35))
                .andExpect(jsonPath("$.maxCallSeconds").value(120))
                .andExpect(jsonPath("$.maxCallCostMinor").value(70));
        mvc.perform(get(unfunded).header("Authorization", root)).andExpect(status().isOk())
                .andExpect(jsonPath("$.availableMinor").value(0))
                .andExpect(jsonPath("$.ratePerMinuteMinor").value(20));
        mvc.perform(get(unfunded + "/transactions").header("Authorization", root))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        assertThat(wallets.existsById(otherTenant)).isFalse();
        update(call, "{\"status\":\"COMPLETED\",\"durationSeconds\":60}");
        mvc.perform(get(ADMIN_WALLET).header("Authorization", root))
                .andExpect(jsonPath("$.availableMinor").value(465))
                .andExpect(jsonPath("$.reservedMinor").value(0));
        mvc.perform(get(ADMIN_WALLET + "/transactions").header("Authorization", root))
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.content[?(@.kind=='CHARGE')].callId").value(call.toString()));
    }

    @Test
    void paymentReferencesAndCreditingActorAreAdminOnly() throws Exception {
        credit(root, "invoice-1", 500).andExpect(status().isOk());
        credit(root, "invoice-1", 500).andExpect(status().isOk());
        credit(root, "invoice-2", 250).andExpect(status().isOk());
        String ledger = ADMIN_WALLET + "/transactions";
        mvc.perform(get(ledger).param("size", "1").header("Authorization", root))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.last").value(false))
                .andExpect(jsonPath("$.content[0].source").value("MANUAL"))
                .andExpect(jsonPath("$.content[0].reference").value("invoice-2"))
                .andExpect(jsonPath("$.content[0].creditedBy").value(rootId.toString()));
        mvc.perform(get(ledger).param("page", "1").param("size", "1").header("Authorization", root))
                .andExpect(jsonPath("$.last").value(true))
                .andExpect(jsonPath("$.content[0].reference").value("invoice-1"));
        mvc.perform(get(WALLET + "/transactions").header("Authorization", admin))
                .andExpect(jsonPath("$.content[0].kind").value("CREDIT"))
                .andExpect(jsonPath("$.content[0].reference").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.content[0].creditedBy").doesNotHaveJsonPath());
        for (String params : List.of("?page=-1", "?size=0", "?size=101")) {
            mvc.perform(get(ledger + params).header("Authorization", root)).andExpect(status().isBadRequest());
        }
    }

    @Test
    void adminWalletRequiresEnabledSuperAdminAndKnownTenant() throws Exception {
        for (String path : List.of(ADMIN_WALLET, ADMIN_WALLET + "/transactions")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).header("Authorization", admin)).andExpect(status().isForbidden());
            mvc.perform(get(path).header("Authorization", other)).andExpect(status().isForbidden());
            mvc.perform(get(path.replace(TENANT.toString(), UUID.randomUUID().toString()))
                    .header("Authorization", root)).andExpect(status().isNotFound());
        }
        transaction.executeWithoutResult(status -> entities.createQuery("update User u set u.enabled = false where u.id = :id")
                .setParameter("id", rootId).executeUpdate());
        mvc.perform(get(ADMIN_WALLET).header("Authorization", root)).andExpect(status().isForbidden());
        mvc.perform(get(ADMIN_WALLET + "/transactions").header("Authorization", root)).andExpect(status().isForbidden());
    }

    @Test
    void concurrentManualRetriesAndCallHoldPreserveTheBalance() throws Exception {
        credit(root, "initial", 100).andExpect(status().isOk());
        var gate = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(3);
        try {
            var call = executor.submit(() -> { gate.await(); return reserve("simultaneous"); });
            var credits = List.of("receipt", "receipt").stream().map(key -> executor.submit(() -> {
                gate.await();
                return credit(root, key, 50).andExpect(status().isOk());
            })).toList();
            gate.countDown();
            UUID id = call.get(20, TimeUnit.SECONDS);
            for (var result : credits) result.get(20, TimeUnit.SECONDS);
            mvc.perform(get(ADMIN_WALLET).header("Authorization", root))
                    .andExpect(jsonPath("$.balanceMinor").value(150))
                    .andExpect(jsonPath("$.reservedMinor").value(100))
                    .andExpect(jsonPath("$.availableMinor").value(50));
            update(id, "{\"status\":\"COMPLETED\",\"durationSeconds\":30}");
            balance(admin).andExpect(jsonPath("$.availableMinor").value(140));
            mvc.perform(get(ADMIN_WALLET + "/transactions").header("Authorization", root))
                    .andExpect(jsonPath("$.totalElements").value(5));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void onlySuperAdminsCanChangeSettingsAndFundingLocksCurrency() throws Exception {
        settings(root, true, "INR", 101, 60).andExpect(status().isOk());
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
        settings(root, true, "INR", 101, 60).andExpect(status().isOk());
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
        settings(root, true, "INR", 101, 60).andExpect(status().isOk());
        credit(root, "fund", 1000).andExpect(status().isOk());
        UUID id = reserve("billed");
        settings(root, false, "INR", 101, 60).andExpect(status().isOk());
        credit(root, "more", 100).andExpect(status().isServiceUnavailable());
        dial("paused").andExpect(status().isServiceUnavailable());
        assertThat(calls.countByTenant_Id(TENANT)).isOne();
        assertThat(reserve("billed")).isEqualTo(id);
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
        credit(root, "fund", 99).andExpect(status().isOk());
        dial("test").andExpect(status().isPaymentRequired());
        assertThat(calls.countByTenant_Id(TENANT)).isZero();
        balance(admin).andExpect(jsonPath("$.reservedMinor").value(0));
    }

    @Test
    void repeatDialAndTerminalCallbacksSettleOnlyOnce() throws Exception {
        settings(root, true, "INR", 101, 60).andExpect(status().isOk());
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
        settings(root, true, "INR", 101, 60).andExpect(status().isOk());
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
        credit(root, "fund", 100).andExpect(status().isOk());
        var gate = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> { gate.await(); return dial("first").andReturn().getResponse().getStatus(); });
            var second = executor.submit(() -> { gate.await(); return dial("second").andReturn().getResponse().getStatus(); });
            gate.countDown();
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(202, 402);
            balance(admin).andExpect(jsonPath("$.reservedMinor").value(100));
            assertThat(calls.countByTenant_Id(TENANT)).isOne();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void unfundedTenantsSeeZeroWithoutInitializationAndCannotDial() throws Exception {
        balance(admin).andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.balanceMinor").value(0))
                .andExpect(jsonPath("$.reservedMinor").value(0))
                .andExpect(jsonPath("$.availableMinor").value(0))
                .andExpect(jsonPath("$.ratePerMinuteMinor").value(20))
                .andExpect(jsonPath("$.maxCallSeconds").value(300))
                .andExpect(jsonPath("$.maxCallCostMinor").value(100));
        dial("unfunded").andExpect(status().isPaymentRequired());
        assertThat(wallets.existsById(TENANT)).isFalse();
        assertThat(calls.countByTenant_Id(TENANT)).isZero();
    }

    @Test
    void roundsOnceToCentsAndCapsOverrunsAtTheSavedLimit() throws Exception {
        credit(root, "fund", 500).andExpect(status().isOk());
        UUID partial = reserve("partial");
        assertThat(calls.findPendingOutbound()).anyMatch(c -> c.getId().equals(partial)
                && c.getMaxDurationSeconds() == 300);
        balance(admin).andExpect(jsonPath("$.availableMinor").value(400));
        update(partial, "{\"status\":\"COMPLETED\",\"durationSeconds\":90.01}");
        balance(admin).andExpect(jsonPath("$.availableMinor").value(469));
        UUID overrun = reserve("overrun");
        update(overrun, "{\"status\":\"COMPLETED\",\"durationSeconds\":345}");
        balance(admin).andExpect(jsonPath("$.availableMinor").value(369))
                .andExpect(jsonPath("$.reservedMinor").value(0));
        assertThat(calls.findById(overrun).orElseThrow().getDurationSeconds()).isEqualByComparingTo("345");
        assertThat(calls.findPendingOutbound()).noneMatch(c -> c.getTenantId().equals(TENANT));
    }

    @Test
    void missingFinalCallbackKeepsFundsUntilVerifiedDurationIsReplayed() throws Exception {
        credit(root, "fund", 100).andExpect(status().isOk());
        UUID id = reserve("recover");
        update(id, "{\"status\":\"IN_PROGRESS\",\"failureReason\":\"TWILIO_DISPATCH_UNCONFIRMED\"}");
        assertThat(reserve("recover")).isEqualTo(id);
        assertThat(calls.findPendingOutbound()).noneMatch(c -> c.getId().equals(id));
        dial("another").andExpect(status().isPaymentRequired());
        update(id, "{\"status\":\"CONNECTED\",\"answeredAt\":\"2026-06-01T00:00:00Z\",\"providerSequence\":2}");
        update(id, "{\"status\":\"COMPLETED\",\"providerSequence\":3}");
        update(id, "{\"status\":\"COMPLETED\",\"providerSequence\":2,\"durationSeconds\":1}");
        balance(admin).andExpect(jsonPath("$.reservedMinor").value(100));
        update(id, "{\"status\":\"COMPLETED\",\"providerSequence\":3,\"durationSeconds\":90}");
        update(id, "{\"status\":\"COMPLETED\",\"providerSequence\":3,\"durationSeconds\":90}");
        update(id, "{\"durationSeconds\":240}");
        balance(admin).andExpect(jsonPath("$.availableMinor").value(70))
                .andExpect(jsonPath("$.reservedMinor").value(0));
        assertThat(calls.findById(id).orElseThrow().getDurationSeconds()).isEqualByComparingTo("90");
        mvc.perform(get(WALLET + "/transactions").header("Authorization", admin))
                .andExpect(jsonPath("$.totalElements").value(4));
    }

    @Test
    void concurrentHoldsAndDuplicateSettlementsRemainIndependent() throws Exception {
        credit(root, "fund", 200).andExpect(status().isOk());
        var gate = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(3);
        try {
            var first = executor.submit(() -> { gate.await(); return reserve("first"); });
            var second = executor.submit(() -> { gate.await(); return reserve("second"); });
            gate.countDown();
            UUID a = first.get(20, TimeUnit.SECONDS);
            UUID b = second.get(20, TimeUnit.SECONDS);
            balance(admin).andExpect(jsonPath("$.reservedMinor").value(200))
                    .andExpect(jsonPath("$.availableMinor").value(0));
            var settle = new CountDownLatch(1);
            var jobs = List.of(a, a, b).stream().map(id -> executor.submit(() -> {
                settle.await();
                update(id, id.equals(a) ? "{\"status\":\"COMPLETED\",\"durationSeconds\":1}"
                        : "{\"status\":\"BUSY\"}");
                return id;
            })).toList();
            settle.countDown();
            for (var job : jobs) job.get(20, TimeUnit.SECONDS);
            balance(admin).andExpect(jsonPath("$.availableMinor").value(199))
                    .andExpect(jsonPath("$.reservedMinor").value(0));
            mvc.perform(get(WALLET + "/transactions").header("Authorization", admin))
                    .andExpect(jsonPath("$.totalElements").value(6))
                    .andExpect(jsonPath("$.content[?(@.kind=='CHARGE')].amountMinor").value(1));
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
