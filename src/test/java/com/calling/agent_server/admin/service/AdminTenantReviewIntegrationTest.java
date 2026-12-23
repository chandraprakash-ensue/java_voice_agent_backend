package com.calling.agent_server.admin.service;

import com.calling.agent_server.auth.service.JwtService;
import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.enums.ReviewStatus;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminTenantReviewIntegrationTest extends PostgresIntegrationTest {

    private static final String ENDPOINT = "/api/v1/admin/tenants/{tenantId}/review-status";

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;

    @ParameterizedTest
    @CsvSource({"PENDING,APPROVED", "PENDING,REJECTED", "APPROVED,REJECTED", "REJECTED,APPROVED"})
    void changesReviewDecisionAndRepeatedDecisionKeepsTimestamp(ReviewStatus initial, ReviewStatus decision) throws Exception {
        Tenant tenant = saveTenant(initial);
        UUID tenantId = tenant.getId();
        String token = superAdminToken(true);
        entityManager.clear();

        Tenant previous = tenantRepository.findById(tenantId).orElseThrow();
        Instant previousUpdatedAt = previous.getUpdatedAt();
        Instant createdAt = previous.getCreatedAt();
        Thread.sleep(20);

        MvcResult changed = mockMvc.perform(patch(ENDPOINT, tenantId)
                        .header("Authorization", token).contentType("application/json")
                        .content("{\"reviewStatus\":\"" + decision + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(tenantId.toString()))
                .andExpect(jsonPath("$.reviewStatus").value(decision.name()))
                .andReturn();

        entityManager.clear();
        Tenant updated = tenantRepository.findById(tenantId).orElseThrow();
        assertThat(updated.getReviewStatus()).isEqualTo(decision);
        assertThat(updated.getStatus()).isEqualTo(TenantStatus.SUSPENDED);
        assertThat(updated.getCreatedAt()).isEqualTo(createdAt);
        assertThat(updated.getUpdatedAt()).isAfter(previousUpdatedAt);
        Instant decisionTimestamp = responseTimestamp(changed);
        assertThat(decisionTimestamp).isEqualTo(updated.getUpdatedAt());

        Thread.sleep(20);
        MvcResult repeated = mockMvc.perform(patch(ENDPOINT, tenantId)
                        .header("Authorization", token).contentType("application/json")
                        .content("{\"reviewStatus\":\"" + decision + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(responseTimestamp(repeated)).isEqualTo(decisionTimestamp);
        entityManager.clear();
        assertThat(tenantRepository.findById(tenantId).orElseThrow().getUpdatedAt()).isEqualTo(decisionTimestamp);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"reviewStatus\":\"PENDING\"}", "{\"reviewStatus\":\"UNKNOWN\"}",
            "{\"reviewStatus\":null}", "{}", "{\"reviewStatus\":1}", "{\"reviewStatus\":\"approved\"}"})
    void rejectsInvalidDecisions(String body) throws Exception {
        Tenant tenant = saveTenant(ReviewStatus.APPROVED);
        mockMvc.perform(patch(ENDPOINT, tenant.getId()).header("Authorization", superAdminToken(true))
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
        entityManager.clear();
        assertThat(tenantRepository.findById(tenant.getId()).orElseThrow().getReviewStatus()).isEqualTo(ReviewStatus.APPROVED);
    }

    @Test
    void unknownTenantReturnsNotFound() throws Exception {
        mockMvc.perform(patch(ENDPOINT, UUID.randomUUID()).header("Authorization", superAdminToken(true))
                        .contentType("application/json").content("{\"reviewStatus\":\"APPROVED\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void onlyEnabledSuperAdminsMayReview() throws Exception {
        Tenant tenant = saveTenant(ReviewStatus.PENDING);
        User admin = userRepository.saveAndFlush(new User(tenant, "Tenant admin", randomEmail(), "unused", null));
        User member = new User(tenant, "Member", randomEmail(), "unused", null);
        ReflectionTestUtils.setField(member, "role", Role.TENANT_MEMBER);
        userRepository.saveAndFlush(member);
        String body = "{\"reviewStatus\":\"APPROVED\"}";

        mockMvc.perform(patch(ENDPOINT, tenant.getId()).contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        for (String token : new String[]{bearer(admin), bearer(member), superAdminToken(false)}) {
            mockMvc.perform(patch(ENDPOINT, tenant.getId()).header("Authorization", token)
                            .contentType("application/json").content(body))
                    .andExpect(status().isForbidden());
        }
        assertThat(tenant.getReviewStatus()).isEqualTo(ReviewStatus.PENDING);
    }

    private Tenant saveTenant(ReviewStatus reviewStatus) {
        Tenant tenant = new Tenant("Review test", null);
        tenant.setReviewStatus(reviewStatus);
        ReflectionTestUtils.setField(tenant, "status", TenantStatus.SUSPENDED);
        return tenantRepository.saveAndFlush(tenant);
    }

    private String superAdminToken(boolean enabled) {
        User user = User.createSuperAdmin("Root", randomEmail(), "unused");
        ReflectionTestUtils.setField(user, "enabled", enabled);
        return bearer(userRepository.saveAndFlush(user));
    }

    private String bearer(User user) {
        return "Bearer " + jwtService.generateToken(user);
    }

    private String randomEmail() {
        return UUID.randomUUID() + "@example.test";
    }

    private Instant responseTimestamp(MvcResult result) throws Exception {
        return Instant.parse(JsonMapper.builder().build().readTree(result.getResponse().getContentAsString())
                .get("updatedAt").asText());
    }
}
