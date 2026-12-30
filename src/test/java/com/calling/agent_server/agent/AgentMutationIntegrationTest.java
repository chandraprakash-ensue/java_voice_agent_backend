package com.calling.agent_server.agent;

import com.calling.agent_server.agent.entity.Agent;
import com.calling.agent_server.agent.enums.AgentStatus;
import com.calling.agent_server.agent.repository.AgentRepository;
import com.calling.agent_server.agent.service.ElevenLabsClient;
import com.calling.agent_server.config.InternalWorkerRegistry;
import com.calling.agent_server.config.OutboundProperties.Route;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import java.net.URI;
import java.util.Optional;
import static org.mockito.Mockito.*;
import com.calling.agent_server.auth.service.JwtService;
import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "JAVA_DISPATCH_TOKEN=mock-dispatch-token-01234567890123456789")
@AutoConfigureMockMvc
@Transactional
class AgentMutationIntegrationTest extends PostgresIntegrationTest {

    private static final String ENDPOINT = "/api/v1/agents/{agentId}";
    private static final String STATUS_ENDPOINT = ENDPOINT + "/status";
    private static final String CONFIGURATION = """
            {"title":"  Updated Sales Agent  ","systemPrompt":"Updated system instructions",
             "openingMessage":"Updated greeting","settings":{"language":"en-IN"}}
            """;

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private AgentRepository agentRepository;
    @Autowired private EntityManager entityManager;
    @MockitoBean private InternalWorkerRegistry workers;
    @MockitoBean private ElevenLabsClient provider;

    private Tenant tenant;
    private User admin;
    private Agent agent;

    @BeforeEach
    void createFixture() {
        tenant = saveTenant(TenantStatus.ACTIVE);
        admin = saveUser(tenant, Role.TENANT_ADMIN, true);
        User creator = saveUser(tenant, Role.TENANT_ADMIN, true);
        agent = saveAgent(tenant, creator, AgentStatus.PUBLISHED);
        when(workers.outboundRoute(tenant.getId(), agent.getId())).thenReturn(Optional.of(
                new Route(tenant.getId(), agent.getId(), "worker", "+12025550100", URI.create("http://localhost:7863"))));
        doReturn("agent_mock").when(provider).synchronize(any());
    }

    @Test
    void basicAllowsTwoAgentsIncludingDrafts() throws Exception {
        var basic = entityManager.createQuery("select p from CreditPlan p where p.name = 'Basic'",
                com.calling.agent_server.plan.entity.CreditPlan.class).getSingleResult();
        tenant.assignStarter(basic.getId());
        tenantRepository.saveAndFlush(tenant);
        mockMvc.perform(post("/api/v1/agents").header("Authorization", bearer(admin))
                .contentType("application/json").content(CONFIGURATION)).andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/agents").header("Authorization", bearer(admin))
                .contentType("application/json").content(CONFIGURATION)).andExpect(status().isConflict());
        assertThat(agentRepository.countByTenant_IdAndDeletedAtIsNull(tenant.getId())).isEqualTo(2);
    }

    @Test
    void newlyCreatedAgentStartsAsDraft() throws Exception {
        mockMvc.perform(post("/api/v1/agents").header("Authorization", bearer(admin))
                .contentType("application/json").content(CONFIGURATION)).andExpect(status().isConflict());
        agent.markDeleted();
        agentRepository.saveAndFlush(agent);
        MvcResult result = mockMvc.perform(post("/api/v1/agents").header("Authorization", bearer(admin))
                        .contentType("application/json").content(CONFIGURATION))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn();
        UUID id = UUID.fromString(JsonMapper.builder().build().readTree(result.getResponse().getContentAsString())
                .get("agentId").asText());
        entityManager.flush();
        entityManager.clear();
        assertThat(agentRepository.findById(id).orElseThrow().getStatus()).isEqualTo(AgentStatus.DRAFT);
    }

    @ParameterizedTest
    @CsvSource({
            "DRAFT,PUBLISHED",
            "DRAFT,ARCHIVED",
            "PUBLISHED,DRAFT",
            "PUBLISHED,ARCHIVED",
            "ARCHIVED,DRAFT"
    })
    void allowedLifecycleTransitionsPreserveAgentConfiguration(AgentStatus from, AgentStatus to) throws Exception {
        UUID id = agent.getId();
        agent.setStatus(from);
        if (to == AgentStatus.PUBLISHED) {
            agent.setSettings(JsonNodeFactory.instance.objectNode().put("previousKey", "old")
                    .put("provider", "ELEVENLABS").put("voiceId", "test_voice"));
        }
        agentRepository.saveAndFlush(agent);
        entityManager.clear();
        Agent original = agentRepository.findById(id).orElseThrow();
        Instant createdAt = original.getCreatedAt();
        Instant updatedAt = original.getUpdatedAt();
        UUID creatorId = original.getCreatedBy().getId();
        JsonNode originalSettings = original.getSettings();
        Thread.sleep(20);

        MvcResult result = mockMvc.perform(patch(STATUS_ENDPOINT, id).header("Authorization", bearer(admin))
                        .contentType("application/json").content(statusBody(to)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.agentId").value(id.toString()))
                .andExpect(jsonPath("$.tenantId").value(tenant.getId().toString()))
                .andExpect(jsonPath("$.status").value(to.name()))
                .andExpect(jsonPath("$.title").value("Original agent"))
                .andExpect(jsonPath("$.systemPrompt").value("Original prompt"))
                .andExpect(jsonPath("$.openingMessage").value("Original greeting"))
                .andExpect(jsonPath("$.settings.previousKey").value("old"))
                .andExpect(jsonPath("$.createdBy").value(creatorId.toString()))
                .andReturn();

        entityManager.clear();
        Agent updated = agentRepository.findById(id).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(to);
        assertThat(updated.getTitle()).isEqualTo("Original agent");
        assertThat(updated.getSystemPrompt()).isEqualTo("Original prompt");
        assertThat(updated.getOpeningMessage()).isEqualTo("Original greeting");
        assertThat(updated.getSettings()).isEqualTo(originalSettings);
        assertThat(updated.getTenant().getId()).isEqualTo(tenant.getId());
        assertThat(updated.getCreatedBy().getId()).isEqualTo(creatorId);
        assertThat(updated.getCreatedAt()).isEqualTo(createdAt);
        assertThat(updated.getUpdatedAt()).isAfter(updatedAt).isEqualTo(timestamp(result));
        assertThat(updated.getDeletedAt()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
            "ARCHIVED,PUBLISHED",
            "DRAFT,DRAFT",
            "PUBLISHED,PUBLISHED",
            "ARCHIVED,ARCHIVED"
    })
    void rejectsUnlistedLifecycleTransitions(AgentStatus from, AgentStatus to) throws Exception {
        UUID id = agent.getId();
        agent.setStatus(from);
        agentRepository.saveAndFlush(agent);
        entityManager.clear();
        Instant updatedAt = agentRepository.findById(id).orElseThrow().getUpdatedAt();

        mockMvc.perform(patch(STATUS_ENDPOINT, id).header("Authorization", bearer(admin))
                        .contentType("application/json").content(statusBody(to)))
                .andExpect(status().isConflict());

        entityManager.clear();
        Agent unchanged = agentRepository.findById(id).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(from);
        assertThat(unchanged.getUpdatedAt()).isEqualTo(updatedAt);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "{\"status\":null}", "{\"status\":\"\"}", "{\"status\":\"ACTIVE\"}",
            "{\"status\":\"INACTIVE\"}", "{\"status\":\"published\"}", "{\"status\":1}"
    })
    void rejectsInvalidStatusRequests(String body) throws Exception {
        mockMvc.perform(patch(STATUS_ENDPOINT, agent.getId()).header("Authorization", bearer(admin))
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
        entityManager.clear();
        assertThat(agentRepository.findById(agent.getId()).orElseThrow().getStatus()).isEqualTo(AgentStatus.PUBLISHED);
    }

    @Test
    void putReplacesConfigurationAndPreservesOwnershipCreatorAndLifecycle() throws Exception {
        UUID id = agent.getId();
        String token = bearer(admin);
        entityManager.clear();
        Agent previous = agentRepository.findById(id).orElseThrow();
        Instant createdAt = previous.getCreatedAt();
        Instant oldUpdatedAt = previous.getUpdatedAt();
        UUID creatorId = previous.getCreatedBy().getId();
        Thread.sleep(20);

        MvcResult result = mockMvc.perform(put(ENDPOINT, id).header("Authorization", token)
                        .contentType("application/json").content(CONFIGURATION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.agentId").value(id.toString()))
                .andExpect(jsonPath("$.tenantId").value(tenant.getId().toString()))
                .andExpect(jsonPath("$.title").value("Updated Sales Agent"))
                .andExpect(jsonPath("$.systemPrompt").value("Updated system instructions"))
                .andExpect(jsonPath("$.openingMessage").value("Updated greeting"))
                .andExpect(jsonPath("$.settings.language").value("en-IN"))
                .andExpect(jsonPath("$.settings.previousKey").doesNotExist())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.createdBy").value(creatorId.toString()))
                .andReturn();

        entityManager.clear();
        Agent updated = agentRepository.findById(id).orElseThrow();
        assertThat(updated.getTitle()).isEqualTo("Updated Sales Agent");
        assertThat(updated.getSystemPrompt()).isEqualTo("Updated system instructions");
        assertThat(updated.getOpeningMessage()).isEqualTo("Updated greeting");
        assertThat(updated.getSettings()).isEqualTo(JsonNodeFactory.instance.objectNode().put("language", "en-IN"));
        assertThat(updated.getTenant().getId()).isEqualTo(tenant.getId());
        assertThat(updated.getCreatedBy().getId()).isEqualTo(creatorId);
        assertThat(updated.getStatus()).isEqualTo(AgentStatus.PUBLISHED);
        assertThat(updated.getCreatedAt()).isEqualTo(createdAt);
        assertThat(updated.getUpdatedAt()).isAfter(oldUpdatedAt);
        assertThat(updated.getDeletedAt()).isNull();
        Instant firstUpdate = timestamp(result);
        assertThat(firstUpdate).isEqualTo(updated.getUpdatedAt());

        Thread.sleep(20);
        MvcResult repeated = mockMvc.perform(put(ENDPOINT, id).header("Authorization", token)
                        .contentType("application/json").content(CONFIGURATION))
                .andExpect(status().isOk()).andReturn();
        assertThat(timestamp(repeated)).isAfter(firstUpdate);
        entityManager.clear();
        assertThat(agentRepository.findById(id).orElseThrow().getUpdatedAt()).isEqualTo(timestamp(repeated));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"settings\":null"})
    void omittedOrNullSettingsReplaceExistingSettingsWithEmptyObject(String settingsField) throws Exception {
        String body = "{\"title\":\"Agent\",\"systemPrompt\":\"Prompt\",\"openingMessage\":\"Greeting\"" + settingsField + "}";
        mockMvc.perform(put(ENDPOINT, agent.getId()).header("Authorization", bearer(admin))
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings").isEmpty());
        entityManager.clear();
        assertThat(agentRepository.findById(agent.getId()).orElseThrow().getSettings())
                .isEqualTo(JsonNodeFactory.instance.objectNode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "\"en-IN\"", "42", "true"})
    void rejectsNonObjectSettings(String settings) throws Exception {
        String body = "{\"title\":\"Agent\",\"systemPrompt\":\"Prompt\",\"openingMessage\":\"Greeting\",\"settings\":" + settings + "}";
        mockMvc.perform(put(ENDPOINT, agent.getId()).header("Authorization", bearer(admin))
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
        assertThat(agent.getTitle()).isEqualTo("Original agent");
    }

    @Test
    void putRequiresCompleteEditableConfiguration() throws Exception {
        mockMvc.perform(put(ENDPOINT, agent.getId()).header("Authorization", bearer(admin))
                        .contentType("application/json").content("{\"title\":\"Incomplete\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void ownershipComesFromDatabaseEvenWhenTokenContainsAnotherTenant() throws Exception {
        Tenant otherTenant = saveTenant(TenantStatus.ACTIVE);
        Agent otherAgent = saveAgent(otherTenant, saveUser(otherTenant, Role.TENANT_ADMIN, true), AgentStatus.DRAFT);
        User staleTokenUser = new User(otherTenant, "Stale claim", randomEmail(), "unused", null);
        ReflectionTestUtils.setField(staleTokenUser, "id", admin.getId());
        String token = bearer(staleTokenUser);

        mockMvc.perform(put(ENDPOINT, agent.getId()).header("Authorization", token)
                        .contentType("application/json").content(CONFIGURATION))
                .andExpect(status().isOk());
        for (UUID id : List.of(otherAgent.getId(), UUID.randomUUID())) {
            mockMvc.perform(put(ENDPOINT, id).header("Authorization", token)
                            .contentType("application/json").content(CONFIGURATION))
                    .andExpect(status().isNotFound());
            mockMvc.perform(delete(ENDPOINT, id).header("Authorization", token))
                    .andExpect(status().isNotFound());
            mockMvc.perform(patch(STATUS_ENDPOINT, id).header("Authorization", token)
                            .contentType("application/json").content(statusBody(AgentStatus.ARCHIVED)))
                    .andExpect(status().isNotFound());
        }
        entityManager.clear();
        Agent untouched = agentRepository.findById(otherAgent.getId()).orElseThrow();
        assertThat(untouched.getTitle()).isEqualTo("Original agent");
        assertThat(untouched.getStatus()).isEqualTo(AgentStatus.DRAFT);
        assertThat(untouched.getDeletedAt()).isNull();
    }

    @Test
    void softDeletionPreservesRecordAndExcludesItFromBothPaginatedListings() throws Exception {
        UUID id = agent.getId();
        Agent remaining = saveAgent(tenant, admin, AgentStatus.DRAFT);
        Agent secondRemaining = saveAgent(tenant, admin, AgentStatus.ARCHIVED);
        Tenant otherTenant = saveTenant(TenantStatus.ACTIVE);
        saveAgent(otherTenant, saveUser(otherTenant, Role.TENANT_ADMIN, true), AgentStatus.PUBLISHED);
        String token = bearer(admin);
        String rootToken = bearer(userRepository.saveAndFlush(User.createSuperAdmin("Root", randomEmail(), "unused")));
        entityManager.clear();
        Agent previous = agentRepository.findById(id).orElseThrow();
        Instant createdAt = previous.getCreatedAt();
        UUID creatorId = previous.getCreatedBy().getId();
        JsonNode originalSettings = previous.getSettings();

        mockMvc.perform(delete(ENDPOINT, id).header("Authorization", token))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        entityManager.flush();
        entityManager.clear();

        Agent deleted = agentRepository.findById(id).orElseThrow();
        assertThat(deleted.getDeletedAt()).isNotNull();
        assertThat(deleted.getTenant().getId()).isEqualTo(tenant.getId());
        assertThat(deleted.getTitle()).isEqualTo("Original agent");
        assertThat(deleted.getSystemPrompt()).isEqualTo("Original prompt");
        assertThat(deleted.getOpeningMessage()).isEqualTo("Original greeting");
        assertThat(deleted.getSettings()).isEqualTo(originalSettings);
        assertThat(deleted.getStatus()).isEqualTo(AgentStatus.PUBLISHED);
        assertThat(deleted.getCreatedBy().getId()).isEqualTo(creatorId);
        assertThat(deleted.getCreatedAt()).isEqualTo(createdAt);
        Instant deletedAt = deleted.getDeletedAt();

        assertListing("/api/v1/agents", token, remaining.getId(), secondRemaining.getId());
        assertListing("/api/v1/admin/tenants/" + tenant.getId() + "/agents", rootToken,
                remaining.getId(), secondRemaining.getId());

        mockMvc.perform(delete(ENDPOINT, id).header("Authorization", token))
                .andExpect(status().isNotFound());
        mockMvc.perform(put(ENDPOINT, id).header("Authorization", token)
                        .contentType("application/json").content(CONFIGURATION))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch(STATUS_ENDPOINT, id).header("Authorization", token)
                        .contentType("application/json").content(statusBody(AgentStatus.ARCHIVED)))
                .andExpect(status().isNotFound());
        entityManager.clear();
        assertThat(agentRepository.findById(id).orElseThrow().getDeletedAt()).isEqualTo(deletedAt);
    }

    @Test
    void disabledOrDemotedAccountsAndOtherRolesCannotMutateAgents() throws Exception {
        User disabled = saveUser(tenant, Role.TENANT_ADMIN, false);
        User member = saveUser(tenant, Role.TENANT_MEMBER, true);
        User root = userRepository.saveAndFlush(User.createSuperAdmin("Root", randomEmail(), "unused"));
        User demoted = saveUser(tenant, Role.TENANT_ADMIN, true);
        String staleRoleToken = bearer(demoted);
        ReflectionTestUtils.setField(demoted, "role", Role.TENANT_MEMBER);
        userRepository.saveAndFlush(demoted);

        mockMvc.perform(put(ENDPOINT, agent.getId()).contentType("application/json").content(CONFIGURATION))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(ENDPOINT, agent.getId())).andExpect(status().isUnauthorized());
        mockMvc.perform(patch(STATUS_ENDPOINT, agent.getId()).contentType("application/json")
                        .content(statusBody(AgentStatus.ARCHIVED)))
                .andExpect(status().isUnauthorized());
        for (String token : List.of(bearer(disabled), bearer(member), bearer(root), staleRoleToken)) {
            assertMutationForbidden(token);
        }
        assertThat(agent.getDeletedAt()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = TenantStatus.class, names = {"PENDING_VERIFICATION", "SUSPENDED", "CLOSED"})
    void inactiveTenantsCannotMutateAgents(TenantStatus statusValue) throws Exception {
        String token = bearer(admin);
        ReflectionTestUtils.setField(tenant, "status", statusValue);
        tenantRepository.saveAndFlush(tenant);
        assertMutationForbidden(token);
    }

    @Test
    void existingFrontendOriginCanPreflightNewMethods() throws Exception {
        for (String method : List.of("PUT", "DELETE")) {
            mockMvc.perform(options(ENDPOINT, agent.getId()).header("Origin", "http://localhost:5173")
                            .header("Access-Control-Request-Method", method).header("Access-Control-Request-Headers", "Authorization,Content-Type"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
        }
        mockMvc.perform(options(STATUS_ENDPOINT, agent.getId()).header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "PATCH")
                        .header("Access-Control-Request-Headers", "Authorization,Content-Type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
    }

    private void assertListing(String path, String token, UUID firstId, UUID secondId) throws Exception {
        mockMvc.perform(get(path).header("Authorization", token).param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[*].agentId", org.hamcrest.Matchers.containsInAnyOrder(firstId.toString(), secondId.toString())))
                .andExpect(jsonPath("$.totalElements").value(2));
        mockMvc.perform(get(path).header("Authorization", token).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2));
    }

    private void assertMutationForbidden(String token) throws Exception {
        mockMvc.perform(put(ENDPOINT, agent.getId()).header("Authorization", token)
                        .contentType("application/json").content(CONFIGURATION))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(ENDPOINT, agent.getId()).header("Authorization", token))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch(STATUS_ENDPOINT, agent.getId()).header("Authorization", token)
                        .contentType("application/json").content(statusBody(AgentStatus.ARCHIVED)))
                .andExpect(status().isForbidden());
    }

    private String statusBody(AgentStatus value) {
        return "{\"status\":\"" + value.name() + "\"}";
    }

    private Tenant saveTenant(TenantStatus statusValue) {
        Tenant result = new Tenant("Test tenant", null);
        ReflectionTestUtils.setField(result, "status", statusValue);
        return tenantRepository.saveAndFlush(result);
    }

    private User saveUser(Tenant tenant, Role role, boolean enabled) {
        User user = new User(tenant, "Test user", randomEmail(), "unused", null);
        ReflectionTestUtils.setField(user, "role", role);
        ReflectionTestUtils.setField(user, "enabled", enabled);
        return userRepository.saveAndFlush(user);
    }

    @Test
    void publicationRequiresConfigurationAndRejectsServerFields() throws Exception {
        agent.setStatus(AgentStatus.DRAFT);
        agentRepository.saveAndFlush(agent);
        publish().andExpect(status().isBadRequest());
        mockMvc.perform(put(ENDPOINT, agent.getId()).header("Authorization", bearer(admin))
                        .contentType("application/json").content(CONFIGURATION.replace("language", "providerAgentId")))
                .andExpect(status().isBadRequest());
        verify(provider, never()).synchronize(any());
    }

    @Test
    void missingWorkerRoutePreventsPublication() throws Exception {
        makeDraft();
        when(workers.outboundRoute(tenant.getId(), agent.getId())).thenReturn(Optional.empty());
        publish().andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("No outbound worker route for this agent"));
        verify(provider, never()).synchronize(any());
    }

    @Test
    void provisioningFailureLeavesDraftAndUncertainCreationCannotBeRetried() throws Exception {
        makeDraft();
        doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY))
                .when(provider).synchronize(any());
        publish().andExpect(status().isBadGateway());
        assertThat(agent.getStatus()).isEqualTo(AgentStatus.DRAFT);
        assertThat(agent.getProvisioningStatus()).isEqualTo("UNCERTAIN");
        publish().andExpect(status().isConflict());
        verify(provider, times(1)).synchronize(any());
    }

    @Test
    void republishingUsesExistingProviderIdentity() throws Exception {
        makeDraft();
        publish().andExpect(status().isOk()).andExpect(jsonPath("$.outboundReady").value(true));
        mockMvc.perform(patch(STATUS_ENDPOINT, agent.getId()).header("Authorization", bearer(admin))
                        .contentType("application/json").content(statusBody(AgentStatus.DRAFT)))
                .andExpect(status().isOk());
        publish().andExpect(status().isOk());
        verify(provider).synchronize(argThat(request -> "agent_mock".equals(request.runtime().providerAgentId())));
    }

    private void makeDraft() {
        agent.setStatus(AgentStatus.DRAFT);
        agent.setSettings(JsonNodeFactory.instance.objectNode().put("provider", "ELEVENLABS").put("voiceId", "voice"));
        agentRepository.saveAndFlush(agent);
    }

    private org.springframework.test.web.servlet.ResultActions publish() throws Exception {
        return mockMvc.perform(patch(STATUS_ENDPOINT, agent.getId()).header("Authorization", bearer(admin))
                .contentType("application/json").content(statusBody(AgentStatus.PUBLISHED)));
    }

    private Agent saveAgent(Tenant tenant, User creator, AgentStatus statusValue) {
        Agent result = new Agent();
        result.setTenant(tenant);
        result.setTitle("Original agent");
        result.setSystemPrompt("Original prompt");
        result.setOpeningMessage("Original greeting");
        result.setSettings(JsonNodeFactory.instance.objectNode().put("previousKey", "old"));
        result.setStatus(statusValue);
        result.setCreatedBy(creator);
        return agentRepository.saveAndFlush(result);
    }

    private String bearer(User user) {
        return "Bearer " + jwtService.generateToken(user);
    }

    private String randomEmail() {
        return UUID.randomUUID() + "@example.test";
    }

    private Instant timestamp(MvcResult result) throws Exception {
        return Instant.parse(JsonMapper.builder().build().readTree(result.getResponse().getContentAsString())
                .get("updatedAt").asText());
    }
}
