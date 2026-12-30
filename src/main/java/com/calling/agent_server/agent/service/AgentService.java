package com.calling.agent_server.agent.service;

import com.calling.agent_server.agent.dto.AgentResponse;
import com.calling.agent_server.agent.dto.CreateAgentRequest;
import com.calling.agent_server.agent.entity.Agent;
import com.calling.agent_server.agent.enums.AgentStatus;
import com.calling.agent_server.agent.repository.AgentRepository;
import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import com.calling.agent_server.call.repository.CallLogRepository;
import java.util.Set;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.UUID;

@Service
public class AgentService {
    private final com.calling.agent_server.plan.repository.CreditPlanRepository plans;
    private final AgentRepository agentRepository;
    private final UserRepository userRepository;
    private final TenantRepository tenantRepository;
    private final AgentProvisioner provisioner;
    private final TransactionTemplate transactions;
    private final CallLogRepository calls;

    public AgentService(
            com.calling.agent_server.plan.repository.CreditPlanRepository plans,
            AgentRepository agentRepository,
            UserRepository userRepository,
            TenantRepository tenantRepository,
            AgentProvisioner provisioner,
            PlatformTransactionManager transactionManager,
            CallLogRepository calls
    ) {
        this.plans = plans;
        this.agentRepository = agentRepository;
        this.userRepository = userRepository;
        this.tenantRepository = tenantRepository;
        this.provisioner = provisioner;
        this.transactions = new TransactionTemplate(transactionManager);
        this.calls = calls;
    }

    @Transactional
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public AgentResponse createAgent(
            CreateAgentRequest request,
            Authentication authentication
    ) {
        User user = requireActiveTenantAdmin(authentication);

        Tenant tenant = tenantRepository.findByIdForUpdate(user.getTenant().getId()).orElseThrow();
        var plan = (tenant.getPlanId() == null ? plans.findByStarterTrue() : plans.findById(tenant.getPlanId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "No active plan"));
        if (agentRepository.countByTenant_IdAndDeletedAtIsNull(tenant.getId()) >= plan.getAgentLimit()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Upgrade your plan to create another agent.");
        }
        Agent agent = new Agent();
        agent.setTenant(user.getTenant());
        applyConfiguration(agent, request);
        agent.setStatus(AgentStatus.DRAFT);
        agent.setCreatedBy(user);

        return toAgentResponse(agentRepository.save(agent));
    }

    @Transactional
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public AgentResponse updateAgent(UUID agentId, CreateAgentRequest request, Authentication authentication) {
        User user = requireActiveTenantAdmin(authentication);
        Agent agent = findAvailableAgent(agentId, user.getTenant().getId());
        requireIdle(agent);
        if (agent.isRuntimeReady()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Move the agent to DRAFT before editing");
        }
        agent.invalidateRuntime();
        applyConfiguration(agent, request);
        agent.markUpdated();
        return toAgentResponse(agentRepository.saveAndFlush(agent));
    }

    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public AgentResponse updateAgentStatus(UUID agentId, AgentStatus targetStatus, Authentication authentication) {
        if (targetStatus != AgentStatus.PUBLISHED) {
            return transactions.execute(tx -> {
                Agent agent = transition(agentId, targetStatus, authentication);
                agent.setStatus(targetStatus);
                return toAgentResponse(agentRepository.saveAndFlush(agent));
            });
        }
        AgentProvisioner.Plan plan = transactions.execute(tx -> {
            Agent agent = transition(agentId, targetStatus, authentication);
            if ("UNCERTAIN".equals(agent.getProvisioningStatus())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Confirm the provider agent identity before retrying creation");
            }
            if (calls.hasActiveOutbound(agentId)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Wait for outbound calls to finish before publishing");
            }
            var prepared = provisioner.prepare(agent);
            agent.startSync();
            return prepared;
        });
        String providerId;
        try {
            providerId = provisioner.synchronize(plan);
        } catch (RuntimeException error) {
            boolean rejected = error instanceof ResponseStatusException response
                    && (response.getStatusCode().is4xxClientError() || response.getStatusCode() == HttpStatus.SERVICE_UNAVAILABLE);
            boolean uncertain = plan.request().runtime().providerAgentId() == null && !rejected;
            transactions.executeWithoutResult(tx -> findAvailableAgent(agentId, plan.request().tenantId()).failSync(uncertain));
            throw error;
        }
        AgentResponse result = transactions.execute(tx -> {
            Agent agent = findAvailableAgent(agentId, plan.request().tenantId());
            agent.finishSync(providerId, plan.route().workerId());
            // Persist the external ID even if the administrator lost access during synchronization.
            try {
                if (requireActiveTenantAdmin(authentication).getTenant().getId().equals(plan.request().tenantId())) {
                    return toAgentResponse(agentRepository.saveAndFlush(agent));
                }
            } catch (AccessDeniedException denied) {
                // Leave the synchronized agent in DRAFT.
            }
            agent.setStatus(AgentStatus.DRAFT);
            agent.invalidateRuntime();
            return null;
        });
        if (result == null) throw new AccessDeniedException("Agent publication authorization changed");
        return result;
    }

    private Agent transition(UUID id, AgentStatus target, Authentication auth) {
        Agent agent = findAvailableAgent(id, requireActiveTenantAdmin(auth).getTenant().getId());
        requireIdle(agent);
        if (!agent.getStatus().canTransitionTo(target)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid agent status transition");
        }
        return agent;
    }

    private void requireIdle(Agent agent) {
        if ("SYNCING".equals(agent.getProvisioningStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Agent provisioning is in progress");
        }
    }

    @Transactional
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public void deleteAgent(UUID agentId, Authentication authentication) {
        User user = requireActiveTenantAdmin(authentication);
        Agent agent = findAvailableAgent(agentId, user.getTenant().getId());
        requireIdle(agent);
        agent.markDeleted();
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public PageResponse<AgentResponse> getMyAgents(
            Authentication authentication,
            int page,
            int size
    ) {
        User user = requireEnabledUser(authentication, Role.TENANT_ADMIN);
        if (user.getTenant() == null || (user.getTenant().getStatus() != TenantStatus.ACTIVE
                && user.getTenant().getStatus() != TenantStatus.PENDING_VERIFICATION)) {
            throw new AccessDeniedException("Tenant unavailable");
        }
        return findAgentsByTenant(user.getTenant().getId(), page, size);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public PageResponse<AgentResponse> getTenantAgents(
            UUID tenantId,
            Authentication authentication,
            int page,
            int size
    ) {
        requireEnabledUser(authentication, Role.SUPER_ADMIN);

        if (!tenantRepository.existsById(tenantId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Tenant not found"
            );
        }

        return findAgentsByTenant(tenantId, page, size);
    }

    private Agent findAvailableAgent(UUID agentId, UUID tenantId) {
        return agentRepository.findByIdAndTenant_IdAndDeletedAtIsNull(agentId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Agent not found"));
    }

    private void applyConfiguration(Agent agent, CreateAgentRequest request) {
        JsonNode settings = request.settings();
        if (settings == null || settings.isNull()) {
            settings = JsonNodeFactory.instance.objectNode();
        }
        if (!settings.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Settings must be a JSON object");
        }
        for (var property : settings.properties()) {
            if (!Set.of("provider", "voiceId", "language").contains(property.getKey())
                    || !property.getValue().isString()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only provider, voiceId and language settings are supported");
            }
        }

        agent.setTitle(request.title().trim());
        agent.setSystemPrompt(request.systemPrompt());
        agent.setOpeningMessage(request.openingMessage());
        agent.setSettings(settings);
    }

    private User requireActiveTenantAdmin(Authentication authentication) {
        User user = requireEnabledUser(authentication, Role.TENANT_ADMIN);
        Tenant tenant = user.getTenant();
        if (tenant == null || tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new AccessDeniedException("Tenant is not active");
        }
        return user;
    }

    private User requireEnabledUser(Authentication authentication, Role role) {
        if (authentication == null) {
            throw new AccessDeniedException("Access denied");
        }

        UUID userId;
        try {
            userId = UUID.fromString(authentication.getName());
        } catch (IllegalArgumentException exception) {
            throw new AccessDeniedException("Access denied");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AccessDeniedException("User not found"));
        if (!user.isEnabled() || user.getRole() != role) {
            throw new AccessDeniedException("Access denied");
        }
        return user;
    }

    private PageResponse<AgentResponse> findAgentsByTenant(
            UUID tenantId,
            int page,
            int size
    ) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid pagination parameters"
            );
        }

        Pageable pageable = PageRequest.of(
                page,
                size,
                Sort.by(
                        Sort.Order.desc("createdAt"),
                        Sort.Order.desc("id")
                )
        );

        Page<AgentResponse> result = agentRepository
                .findAllByTenant_IdAndDeletedAtIsNull(tenantId, pageable)
                .map(this::toAgentResponse);

        return PageResponse.from(result);
    }

    private AgentResponse toAgentResponse(Agent agent) {
        return new AgentResponse(
                agent.getId(),
                agent.getTenant().getId(),
                agent.getTitle(),
                agent.getSystemPrompt(),
                agent.getOpeningMessage(),
                agent.getSettings(),
                agent.getStatus(),
                agent.getCreatedBy().getId(),
                agent.getCreatedAt(),
                agent.getUpdatedAt(),
                agent.getProvisioningStatus(),
                agent.getLastSyncedAt(),
                provisioner.ready(agent)
        );
    }
}
