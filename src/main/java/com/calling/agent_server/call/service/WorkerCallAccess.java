package com.calling.agent_server.call.service;

import com.calling.agent_server.call.entity.CallLog;
import com.calling.agent_server.call.enums.CallDirection;
import com.calling.agent_server.call.repository.CallLogRepository;
import com.calling.agent_server.config.InternalWorkerRegistry;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Component
public class WorkerCallAccess {
    private final CallLogRepository calls;
    private final InternalWorkerRegistry workers;

    public WorkerCallAccess(CallLogRepository calls, InternalWorkerRegistry workers) {
        this.calls = calls;
        this.workers = workers;
    }

    // Serialize each call's mutations, including child retries and metric recalculation.
    CallLog lock(UUID callId) {
        String worker = SecurityContextHolder.getContext().getAuthentication().getName();
        return calls.findByIdAndAgent_IdInAndDeletedAtIsNull(callId, workers.authorizedAgentIds(worker))
                .filter(call -> permits(worker, call))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Call not found"));
    }

    boolean permits(String worker, CallLog call) {
        UUID tenantId = call.getTenant().getId();
        UUID agentId = call.getAgent().getId();
        if (call.getDirection() == CallDirection.OUTBOUND) {
            return worker.equals(call.getMetadata().path("outboundWorkerId").asString())
                    && workers.outboundRoute(tenantId, agentId)
                    .filter(route -> route.workerId().equals(worker)).isPresent();
        }
        return workers.hasAccess(worker, tenantId, agentId);
    }
}
