package com.calling.agent_server.call.service;

import com.calling.agent_server.agent.enums.AgentStatus;
import com.calling.agent_server.agent.repository.AgentRepository;
import com.calling.agent_server.call.dto.InitiateCallRequest;
import com.calling.agent_server.call.dto.InternalCallIdentityResponse;
import com.calling.agent_server.call.entity.CallLog;
import com.calling.agent_server.call.enums.CallDirection;
import com.calling.agent_server.call.repository.CallLogRepository;
import com.calling.agent_server.agent.service.AgentProvisioner;
import tools.jackson.databind.json.JsonMapper;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import com.calling.agent_server.wallet.service.WalletService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import com.calling.agent_server.call.repository.WorkerCapacityRepository;
import com.calling.agent_server.wallet.repository.WalletHoldRepository;
import org.springframework.beans.factory.annotation.Value;
import java.util.Objects;
import java.util.UUID;

@Service
public class OutboundCallService {
    private final UserRepository users;
    private final TenantRepository tenants;
    private final AgentRepository agents;
    private final CallLogRepository calls;
    private final AgentProvisioner provisioner;
    private final WalletService wallet;
    private final WorkerCapacityRepository capacity;
    private final WalletHoldRepository holds;
    private final boolean bulkEnabled;
    private final JsonMapper json = JsonMapper.builder().build();

    public OutboundCallService(UserRepository users, TenantRepository tenants, AgentRepository agents, CallLogRepository calls,
                               AgentProvisioner provisioner, WalletService wallet, WorkerCapacityRepository capacity,
                               WalletHoldRepository holds, @Value("${app.outbound.bulk-enabled:false}") boolean bulkEnabled) {
        this.capacity = capacity;
        this.holds = holds;
        this.bulkEnabled = bulkEnabled;
        this.users = users;
        this.tenants = tenants;
        this.agents = agents;
        this.calls = calls;
        this.provisioner = provisioner;
        this.wallet = wallet;
    }

    @Transactional
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public InternalCallIdentityResponse initiate(String key, InitiateCallRequest request) {
        if (key == null || key.startsWith("batch.") || !key.matches("[A-Za-z0-9._-]{1,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Supply a valid Idempotency-Key");
        }

        var auth = SecurityContextHolder.getContext().getAuthentication();
        var user = users.findById(UUID.fromString(auth.getName()))
                .filter(candidate -> candidate.isEnabled() && candidate.getRole() == Role.TENANT_ADMIN)
                .orElseThrow(() -> new AccessDeniedException("Account unavailable"));
        if (user.getTenant() == null) {
            throw new AccessDeniedException("Tenant unavailable");
        }
        UUID tenantId = user.getTenant().getId();
        // Lock before checking the key. Every request in the tenant uses the same lock, even across agents.
        if (tenants.findByIdForUpdate(tenantId).filter(t -> t.getStatus() == TenantStatus.ACTIVE).isEmpty()) {
            throw new AccessDeniedException("Inactive tenant");
        }
        String customer = optionalName(request.customerName());
        String company = optionalName(request.companyName());
        var existing = calls.findOutboundByKey(tenantId, key);
        if (existing.isPresent()) {
            CallLog call = existing.get();
            if (call.getDeletedAt() != null || !call.getAgent().getId().equals(request.agentId())
                    || !call.getToNumber().equals(request.toNumber()) || !Objects.equals(call.getCustomerName(), customer)
                    || !Objects.equals(call.getCompanyName(), company)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency-Key already used");
            }
            return identity(call);
        }

        var prepared = prepare(tenantId, request.agentId());
        var slot = capacityFor(tenantId, prepared.plan());
        return identity(admit(key, request, prepared, slot, wallet.quote(tenantId)));
    }

    record Prepared(com.calling.agent_server.agent.entity.Agent agent, AgentProvisioner.Plan plan) {}

    Prepared prepare(UUID tenantId, UUID agentId) {
        var agent = agents.findByIdAndTenant_IdAndDeletedAtIsNull(agentId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Agent unavailable"));
        if (agent.getStatus() != AgentStatus.PUBLISHED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Agent must be published");
        }
        var plan = provisioner.prepare(agent);
        if (!agent.isRuntimeReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Agent runtime is not provisioned. Republish the agent.");
        }
        return new Prepared(agent, plan);
    }

    com.calling.agent_server.call.entity.WorkerCapacity capacityFor(UUID tenant, AgentProvisioner.Plan plan) {
        if (!bulkEnabled) return null;
        String worker = plan.route().workerId();
        capacity.ensureConfiguredWorker(worker);
        var slot = capacity.findLockedByWorkerId(worker).orElseThrow();
        if (holds.existsByWallet_TenantIdAndSettledAtIsNull(tenant) || slot.busy() || calls.hasOpenWorkerHold(worker)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An outbound call is already in progress");
        }
        return slot;
    }

    CallLog admit(String key, InitiateCallRequest request, Prepared prepared,
                  com.calling.agent_server.call.entity.WorkerCapacity slot, WalletService.Quote quote) {
        var agent = prepared.agent();
        var plan = prepared.plan();
        var route = plan.route();

        var call = new CallLog(agent, CallDirection.OUTBOUND);
        call.setFromNumber(route.callerNumber());
        call.setToNumber(request.toNumber());
        call.setCustomerName(optionalName(request.customerName()));
        call.setCompanyName(optionalName(request.companyName()));
        ObjectNode runtime = json.valueToTree(plan.request().runtime());
        runtime.put("agentName", plan.request().title());
        call.setMetadata(JsonNodeFactory.instance.objectNode()
                .put("outboundIdempotencyKey", key)
                .put("outboundWorkerId", route.workerId())
                .put("outboundDispatchPending", true)
                .set("outboundRuntime", runtime));
        calls.saveAndFlush(call);
        wallet.reserve(call, quote);
        if (slot != null) slot.occupy(call.getId());
        return call;
    }

    private String optionalName(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private InternalCallIdentityResponse identity(CallLog call) {
        return new InternalCallIdentityResponse(call.getId(), call.getTenant().getId(), call.getAgent().getId(),
                call.getCallSid(), call.getStatus());
    }
}
