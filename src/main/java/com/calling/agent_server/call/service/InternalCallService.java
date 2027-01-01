package com.calling.agent_server.call.service;

import com.calling.agent_server.agent.entity.Agent;
import com.calling.agent_server.agent.enums.AgentStatus;
import com.calling.agent_server.call.dto.UpdateCallRequest;
import com.calling.agent_server.call.dto.UpdatedCallResponse;
import com.calling.agent_server.call.enums.CallStatus;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import com.calling.agent_server.agent.repository.AgentRepository;
import com.calling.agent_server.call.dto.InternalCallIdentityResponse;
import com.calling.agent_server.call.dto.RegisterInboundCallRequest;
import com.calling.agent_server.call.entity.CallLog;
import com.calling.agent_server.call.enums.CallDirection;
import com.calling.agent_server.call.repository.CallLogRepository;
import com.calling.agent_server.config.InternalWorkerProperties.InboundRoute;
import com.calling.agent_server.config.InternalWorkerRegistry;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.wallet.service.WalletService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Service
public class InternalCallService {

    private final CallLogRepository callLogRepository;
    private final AgentRepository agentRepository;
    private final InternalWorkerRegistry workerRegistry;
    private final WorkerCallAccess access;
    private final CallStorage storage;
    private final BatchLifecycle lifecycle;
    private final WalletService wallet;
    private static final String UNCONFIRMED_DISPATCH = "TWILIO_DISPATCH_UNCONFIRMED";
    private static final Set<String> RESERVED = Set.of("twilioAccountSid", "providerSequence", "tenantId", "agentId",
            "callId", "callSid", "outboundIdempotencyKey", "outboundWorkerId", "outboundDispatchPending", "outboundRuntime",
            "outboundClaim", "outboundLeaseUntil", "outboundAttempts");

    public InternalCallService(CallLogRepository callLogRepository, AgentRepository agentRepository,
                               InternalWorkerRegistry workerRegistry, WorkerCallAccess access, CallStorage storage,
                               WalletService wallet, BatchLifecycle lifecycle) {
        this.lifecycle = lifecycle;
        this.storage = storage;
        this.access = access;
        this.callLogRepository = callLogRepository;
        this.agentRepository = agentRepository;
        this.workerRegistry = workerRegistry;
        this.wallet = wallet;
    }

    @Transactional
    @PreAuthorize("hasAuthority('" + InternalWorkerRegistry.CALL_AUTHORITY + "')")
    public Registration registerInboundCall(RegisterInboundCallRequest request) {
        if (!CallDirection.INBOUND.name().equals(request.direction())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Direction must be INBOUND");
        }
        InboundRoute route = workerRegistry.requireInboundRoute(workerId(), request.twilioAccountSid(), request.toNumber());

        var existing = callLogRepository.findByCallSid(request.callSid());
        if (existing.isPresent()) {
            return registration(existing.get(), route, false);
        }

        Agent agent = agentRepository.findByIdAndTenant_IdAndDeletedAtIsNull(route.agentId(), route.tenantId())
                .orElseThrow(() -> new AccessDeniedException("Configured inbound agent is unavailable"));
        if (agent.getTenant().getStatus() != TenantStatus.ACTIVE || agent.getStatus() != AgentStatus.PUBLISHED) {
            throw new AccessDeniedException("Production calls require an active tenant and published agent");
        }

        int inserted = callLogRepository.insertInboundIfAbsent(route.tenantId(), route.agentId(),
                request.callSid(), request.fromNumber(), route.calledNumber(), request.startedAt(), route.twilioAccountSid());

        CallLog call = callLogRepository.findByCallSid(request.callSid())
                .orElseThrow(() -> new IllegalStateException("Registered call could not be retrieved"));
        return registration(call, route, inserted == 1);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('" + InternalWorkerRegistry.CALL_AUTHORITY + "')")
    public InternalCallIdentityResponse getBySid(String callSid) {
        String workerId = workerId();
        CallLog call = callLogRepository.findByCallSidAndAgent_IdInAndDeletedAtIsNull(
                        callSid, workerRegistry.authorizedAgentIds(workerId))
                .filter(candidate -> access.permits(workerId, candidate))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Call not found"));
        return toIdentity(call);
    }

    @Transactional
    @PreAuthorize("hasAuthority('" + InternalWorkerRegistry.CALL_AUTHORITY + "')")
    public UpdatedCallResponse update(UUID callId, UpdateCallRequest request) {
        CallLog call = access.lock(callId);
        if (request.callJsonBucket() != null || request.callJsonStorageKey() != null) {
            storage.validateJson(call, request.callJsonBucket(), request.callJsonStorageKey());
            call.setCallJsonBucket(request.callJsonBucket());
            call.setCallJsonStorageKey(request.callJsonStorageKey());
        }
        if (request.callSid() != null && !request.callSid().equals(call.getCallSid())) {
            if (call.getCallSid() != null || callLogRepository.findByCallSid(request.callSid()).isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "CallSid already assigned");
            }
            call.setCallSid(request.callSid());
        }
        if (call.getDirection() == CallDirection.OUTBOUND && call.getCallSid() != null
                && UNCONFIRMED_DISPATCH.equals(call.getFailureReason())) {
            call.setFailureReason(null);
        }
        if (!stale(call, request)) {
            applyUpdate(call, request);
        } else if (call.getDirection() == CallDirection.OUTBOUND && stage(call.getStatus()) == 4
                && request.status() == call.getStatus() && request.providerSequence() != null
                && request.providerSequence() == call.getMetadata().path("providerSequence").asLong()
                && call.getDurationSeconds() == null && request.durationSeconds() != null
                && wallet.hasOpenHold(callId)) {
            // A replay of the same final event may fill in only its missing billing duration.
            call.setDurationSeconds(request.durationSeconds());
        }
        try {
            callLogRepository.saveAndFlush(call);
        } catch (DataIntegrityViolationException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CallSid already assigned", conflict);
        }
        lifecycle.settle(call, UNCONFIRMED_DISPATCH.equals(call.getFailureReason())
                || (stage(call.getStatus()) == 4 && call.getDurationSeconds() == null));
        return UpdatedCallResponse.from(call);
    }

    private boolean stale(CallLog call, UpdateCallRequest request) {
        JsonNode sequence = call.getMetadata().get("providerSequence");
        if (sequence != null && request.providerSequence() != null && request.providerSequence() <= sequence.asLong()) {
            return true;
        }
        if (request.status() == null) {
            return false;
        }
        int current = stage(call.getStatus());
        return stage(request.status()) < current || (current == 4 && request.status() != call.getStatus());
    }

    private int stage(CallStatus status) {
        return switch (status) {
            case QUEUED -> 0;
            case IN_PROGRESS -> 1;
            case RINGING -> 2;
            case CONNECTED -> 3;
            case COMPLETED, FAILED, NOT_CONNECTED, BUSY, NO_ANSWER, CANCELED -> 4;
        };
    }

    private void applyUpdate(CallLog call, UpdateCallRequest request) {
        Instant start = request.startedAt() == null ? call.getStartedAt() : request.startedAt();
        Instant answer = request.answeredAt() == null ? call.getAnsweredAt() : request.answeredAt();
        Instant end = request.endedAt() == null ? call.getEndedAt() : request.endedAt();
        if (after(start, answer) || after(start, end) || after(answer, end)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Call timestamps are out of order");
        }
        call.setStartedAt(start);
        call.setAnsweredAt(answer);
        call.setEndedAt(end);
        boolean finalDuration = call.getDirection() == CallDirection.OUTBOUND
                && stage(call.getStatus()) == 4 && call.getDurationSeconds() != null;
        if (request.status() != null) call.setStatus(request.status());
        if (request.durationSeconds() != null && !finalDuration) call.setDurationSeconds(request.durationSeconds());
        if (request.outcome() != null) call.setOutcome(request.outcome());
        if (request.failureReason() != null && !(call.getDirection() == CallDirection.OUTBOUND
                && call.getCallSid() != null && UNCONFIRMED_DISPATCH.equals(request.failureReason()))) {
            call.setFailureReason(request.failureReason());
        }

        ObjectNode metadata = (ObjectNode) call.getMetadata().deepCopy();
        if (request.metadata() != null) {
            request.metadata().properties().forEach(entry -> {
                if (!RESERVED.contains(entry.getKey())) {
                    metadata.set(entry.getKey(), entry.getValue());
                }
            });
        }
        if (request.providerSequence() != null) metadata.put("providerSequence", request.providerSequence());
        call.setMetadata(metadata);
    }

    private boolean after(Instant first, Instant second) {
        return first != null && second != null && first.isAfter(second);
    }

    private Registration registration(CallLog call, InboundRoute route, boolean created) {
        JsonNode account = call.getMetadata().get("twilioAccountSid");
        if (!route.tenantId().equals(call.getTenant().getId())
                || !route.agentId().equals(call.getAgent().getId())
                || call.getDirection() != CallDirection.INBOUND
                || (call.getToNumber() != null && !route.calledNumber().equals(call.getToNumber()))
                || (account != null && !account.isNull() && !route.twilioAccountSid().equals(account.asText()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CallSid is already registered to a different call route");
        }
        if (call.getDeletedAt() != null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Call not found");
        }
        return new Registration(created, toIdentity(call));
    }

    private InternalCallIdentityResponse toIdentity(CallLog call) {
        return new InternalCallIdentityResponse(call.getId(), call.getTenant().getId(),
                call.getAgent().getId(), call.getCallSid(), call.getStatus());
    }

    private String workerId() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    public record Registration(boolean created, InternalCallIdentityResponse identity) {}
}
