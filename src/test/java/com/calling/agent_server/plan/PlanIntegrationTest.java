package com.calling.agent_server.plan;

import com.calling.agent_server.auth.service.JwtService;
import com.calling.agent_server.support.CallFixtures;
import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.repository.UserRepository;
import com.calling.agent_server.wallet.repository.WalletRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(CallFixtures.class)
class PlanIntegrationTest extends PostgresIntegrationTest {
    private static final String ADMIN = "/api/v1/admin/plans";
    private static final String PUBLIC_CATALOG = "/api/v1/plans";
    private static final String BODY = """
            {"name":"  Growth  ","description":"  Calling package  ","currency":"USD",
             "priceMinor":1200,"agentLimit":2,"featured":false}
            """;

    @Autowired private MockMvc mvc;
    @Autowired private UserRepository users;
    @Autowired private WalletRepository wallets;
    @Autowired private CallFixtures fixtures;
    @Autowired private JwtService jwt;
    @Autowired private JsonMapper json;
    @Autowired private TransactionTemplate transaction;
    @Autowired private EntityManager entities;

    private final UUID tenantId = UUID.randomUUID();
    private UUID rootId;
    private String admin;
    private String tenant;

    @BeforeEach
    void setup() {
        var root = users.saveAndFlush(User.createSuperAdmin("Root", UUID.randomUUID() + "@example.test", "unused"));
        rootId = root.getId();
        admin = "Bearer " + jwt.generateToken(root);
        tenant = "Bearer " + jwt.generateToken(fixtures.createOwner(tenantId, "Catalog"));
    }

    @AfterEach
    void cleanup() {
        transaction.executeWithoutResult(status -> {
            entities.createQuery("delete from CreditPlanRevision r where r.plan.id in (select p.id from CreditPlan p where p.createdBy.id = :id)")
                    .setParameter("id", rootId).executeUpdate();
            entities.createQuery("delete from CreditPlan p where p.createdBy.id = :id").setParameter("id", rootId).executeUpdate();
            entities.createQuery("update WalletSettings s set s.currency = 'USD', s.updatedBy = null where s.updatedBy.id = :id")
                    .setParameter("id", rootId).executeUpdate();
            fixtures.removeTenants(List.of(tenantId));
            users.deleteById(rootId);
        });
    }

    @Test
    void publicationIsVisibleToActiveTenantsWithoutChangingBilling() throws Exception {
        String id = draft();
        read(tenant, PUBLIC_CATALOG).andExpect(jsonPath("$.totalElements").value(2));
        read(tenant, PUBLIC_CATALOG + "/" + id).andExpect(status().isNotFound());
        change(id, """
                {"version":0,"status":"PUBLISHED","ratePerMinuteMinor":15,"maxCallSeconds":600}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        read(tenant, PUBLIC_CATALOG + "/" + id).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Growth"))
                .andExpect(jsonPath("$.description").value("Calling package"))
                .andExpect(jsonPath("$.ratePerMinuteMinor").value(15))
                .andExpect(jsonPath("$.maxCallSeconds").value(600))
                .andExpect(jsonPath("$.priceMinor").value(1200))
                .andExpect(jsonPath("$.agentLimit").value(2))
                .andExpect(jsonPath("$.credits").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.walletCreditMinor").value(1200))
                .andExpect(jsonPath("$.createdBy").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.updatedAt").doesNotHaveJsonPath());
        read(tenant, PUBLIC_CATALOG).andExpect(jsonPath("$.content[*].id").value(org.hamcrest.Matchers.hasItem(id)))
                .andExpect(jsonPath("$.content[0].updatedBy").doesNotHaveJsonPath());
        read(tenant, "/api/v1/wallet").andExpect(jsonPath("$.ratePerMinuteMinor").value(20))
                .andExpect(jsonPath("$.balanceMinor").value(0));
        assertThat(wallets.existsById(tenantId)).isFalse();
        change(id, "{\"version\":1,\"priceMinor\":1500}").andExpect(status().isOk());
        change(id, "{\"version\":1,\"status\":\"ARCHIVED\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAN_CHANGED")).andExpect(jsonPath("$.detail").isNotEmpty());
        change(id, "{\"version\":2,\"status\":\"ARCHIVED\"}").andExpect(status().isOk());
        read(tenant, PUBLIC_CATALOG + "/" + id).andExpect(status().isNotFound());
        read(tenant, PUBLIC_CATALOG).andExpect(jsonPath("$.totalElements").value(2));
        read(admin, ADMIN + "/" + id).andExpect(jsonPath("$.status").value("ARCHIVED"))
                .andExpect(jsonPath("$.priceMinor").value(1500)).andExpect(jsonPath("$.version").value(3));
        var snapshots = entities.createQuery("select r.snapshot from CreditPlanRevision r where r.plan.id = :id order by r.version",
                JsonNode.class).setParameter("id", UUID.fromString(id)).getResultList();
        assertThat(snapshots).hasSize(4);
        assertThat(snapshots.get(1).path("priceMinor").asInt()).isEqualTo(1200);
        assertThat(snapshots.get(1).path("updatedBy").asString()).isEqualTo(rootId.toString());
    }

    @Test
    void administrativeAndTenantPermissionsAreRechecked() throws Exception {
        String id = draft();
        mvc.perform(get(PUBLIC_CATALOG)).andExpect(status().isUnauthorized());
        read(tenant, ADMIN).andExpect(status().isForbidden());
        read(tenant, ADMIN + "/" + id).andExpect(status().isForbidden());
        create(tenant, BODY).andExpect(status().isForbidden());
        mvc.perform(patch(ADMIN + "/" + id).header("Authorization", tenant).contentType("application/json")
                .content("{\"version\":0,\"status\":\"PUBLISHED\"}")).andExpect(status().isForbidden());
        transaction.executeWithoutResult(status -> {
            entities.createQuery("update Tenant t set t.status = :status where t.id = :id")
                    .setParameter("status", TenantStatus.SUSPENDED).setParameter("id", tenantId).executeUpdate();
            entities.createQuery("update User u set u.enabled = false where u.id = :id").setParameter("id", rootId).executeUpdate();
        });
        read(tenant, PUBLIC_CATALOG).andExpect(status().isForbidden());
        read(tenant, PUBLIC_CATALOG + "/" + id).andExpect(status().isForbidden());
        read(admin, ADMIN).andExpect(status().isForbidden());
        create(admin, BODY).andExpect(status().isForbidden());
        change(id, "{\"version\":0,\"featured\":true}").andExpect(status().isForbidden());
    }

    @Test
    void validatesAmountsTextAndVersionAndFiltersOnWalletCurrency() throws Exception {
        for (String body : List.of(BODY.replace("1200", "1.2"), BODY.replace("\"agentLimit\":2", "\"agentLimit\":0"),
                BODY.replace("1200", "9007199254740992"), BODY.replace("Growth", " "),
                BODY.replace("Growth", "a".repeat(61)), BODY.replace("USD", "ZZZ"))) {
            create(admin, body).andExpect(status().isBadRequest());
        }
        create(admin, BODY.replace("USD", "EUR")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CURRENCY_MISMATCH"));
        String id = draft();
        change(id, "{\"featured\":true}").andExpect(status().isBadRequest());
        change(id, "{\"version\":0,\"name\":\"  \"}").andExpect(status().isBadRequest());
        change(id, "{\"version\":0,\"maxCallSeconds\":14401}").andExpect(status().isBadRequest());
        change(id, "{\"version\":0,\"ratePerMinuteMinor\":0}").andExpect(status().isBadRequest());
        change(id, "{\"version\":0,\"status\":\"PUBLISHED\"}").andExpect(status().isOk());
        transaction.executeWithoutResult(status -> entities.createQuery(
                "update WalletSettings s set s.currency = 'EUR', s.updatedBy = :actor")
                .setParameter("actor", users.findById(rootId).orElseThrow()).executeUpdate());
        read(tenant, PUBLIC_CATALOG).andExpect(jsonPath("$.totalElements").value(0));
        read(tenant, PUBLIC_CATALOG + "/" + id).andExpect(status().isNotFound());
        change(id, "{\"version\":1,\"status\":\"ARCHIVED\"}").andExpect(status().isOk());
        change(id, "{\"version\":2,\"status\":\"PUBLISHED\"}").andExpect(status().isConflict());
    }

    @Test
    void featuredPlansSortFirstWithStablePagingAndStatusFilters() throws Exception {
        String regular = draft();
        String a = draft();
        String b = draft();
        draft();
        for (String id : List.of(a, b, regular)) {
            change(id, "{\"version\":0,\"status\":\"PUBLISHED\",\"featured\":" + !id.equals(regular) + "}")
                    .andExpect(status().isOk());
        }
        var sorted = List.of(a, b).stream().sorted().toList();
        read(admin, ADMIN + "?status=PUBLISHED&size=2").andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.content[0].id").value(sorted.get(0)))
                .andExpect(jsonPath("$.content[1].id").value(sorted.get(1)));
        read(tenant, PUBLIC_CATALOG + "?page=0&size=10").andExpect(jsonPath("$.last").value(true))
                .andExpect(jsonPath("$.content[*].id").value(org.hamcrest.Matchers.hasItem(regular)));
        read(admin, ADMIN + "?status=DRAFT").andExpect(jsonPath("$.totalElements").value(1));
        read(admin, ADMIN + "?size=101").andExpect(status().isBadRequest());
        read(tenant, PUBLIC_CATALOG + "?page=-1").andExpect(status().isBadRequest());
    }

    @Test
    void concurrentEditsFromTheSameVersionCommitExactlyOnce() throws Exception {
        String id = draft();
        var gate = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var jobs = List.of(1350, 1450).stream().map(price -> pool.submit(() -> {
                gate.await();
                return change(id, "{\"version\":0,\"priceMinor\":" + price + "}").andReturn().getResponse().getStatus();
            })).toList();
            gate.countDown();
            assertThat(List.of(jobs.get(0).get(20, TimeUnit.SECONDS), jobs.get(1).get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
            read(admin, ADMIN + "/" + id).andExpect(jsonPath("$.version").value(1));
        } finally {
            pool.shutdownNow();
        }
    }

    private String draft() throws Exception {
        var result = create(admin, BODY).andExpect(status().isCreated())
                .andExpect(jsonPath("$.createdBy").value(rootId.toString()))
                .andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.ratePerMinuteMinor").value(20)).andExpect(jsonPath("$.maxCallSeconds").value(300))
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("id").asString();
    }

    private ResultActions create(String token, String body) throws Exception {
        return mvc.perform(post(ADMIN).header("Authorization", token).contentType("application/json").content(body));
    }

    private ResultActions change(String id, String body) throws Exception {
        return mvc.perform(patch(ADMIN + "/" + id).header("Authorization", admin).contentType("application/json").content(body));
    }

    private ResultActions read(String token, String path) throws Exception {
        return mvc.perform(get(path).header("Authorization", token));
    }
}
