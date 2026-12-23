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
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.UUID;

@Service
public class AgentService {
    private final AgentRepository agentRepository;
    private final UserRepository userRepository;
    private final TenantRepository tenantRepository;

    public AgentService(
            AgentRepository agentRepository,
            UserRepository userRepository,
            TenantRepository tenantRepository
    ) {
        this.agentRepository = agentRepository;
        this.userRepository = userRepository;
        this.tenantRepository = tenantRepository;
    }

    @Transactional
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public AgentResponse createAgent(
            CreateAgentRequest request,
            Authentication authentication
    ) {
        UUID userId = UUID.fromString(authentication.getName());

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AccessDeniedException("User not found"));

        if (!user.isEnabled() || user.getRole() != Role.TENANT_ADMIN){
            throw new AccessDeniedException("User is not authorized to create agents");
        }

        Tenant tenant = user.getTenant();

        if(tenant == null || tenant.getStatus() != TenantStatus.ACTIVE){
            throw new AccessDeniedException("Tenant is not active, possibly verification is pending");
        }

        JsonNode settings = request.settings();

        if(settings == null || settings.isNull()) {
            settings = JsonNodeFactory.instance.objectNode();
        }

        if(!settings.isObject()){
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Settings must be a JSON object"
            );

        }

        Agent agent = new Agent();

        agent.setTenant(tenant);
        agent.setTitle(request.title().trim());
        agent.setSystemPrompt(request.systemPrompt());
        agent.setOpeningMessage(request.openingMessage());
        agent.setSettings(settings);
        agent.setStatus(AgentStatus.DRAFT);
        agent.setCreatedBy(user);

        Agent savedAgent = agentRepository.save(agent);

        return new AgentResponse(
                savedAgent.getId(),
                tenant.getId(),
                savedAgent.getTitle(),
                savedAgent.getSystemPrompt(),
                savedAgent.getOpeningMessage(),
                savedAgent.getSettings(),
                savedAgent.getStatus(),
                user.getId(),
                savedAgent.getCreatedAt(),
                savedAgent.getUpdatedAt()
        );
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public PageResponse<AgentResponse> getMyAgents(
            Authentication authentication,
            int page,
            int size
    ) {
        UUID userId = UUID.fromString(authentication.getName());

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AccessDeniedException("User not found"));

        if(!user.isEnabled() || user.getRole() != Role.TENANT_ADMIN) {
            throw new AccessDeniedException("Access denied");
        }

        Tenant tenant = user.getTenant();

        if(tenant == null || tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new AccessDeniedException("Tenant is not active");
        }

        return findAgentsByTenant(tenant.getId(), page, size);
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
                .findAllByTenant_Id(tenantId, pageable)
                .map(this::toAgentResponse);

        return new PageResponse<>(
                result.getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages(),
                result.isFirst(),
                result.isLast()
        );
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
                agent.getUpdatedAt()
        );
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public PageResponse<AgentResponse> getTenantAgents(
            UUID tenantId,
            Authentication authentication,
            int page,
            int size
    ) {

        UUID userId = UUID.fromString(authentication.getName());

        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new AccessDeniedException("User not found"));

        if (!user.isEnabled() ||
                user.getRole() != Role.SUPER_ADMIN) {
            throw new AccessDeniedException("Access denied");
        }

        if (!tenantRepository.existsById(tenantId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Tenant not found"
            );
        }

        return findAgentsByTenant(tenantId, page, size);
    }
}
