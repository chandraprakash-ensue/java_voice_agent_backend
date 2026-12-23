package com.calling.agent_server.call.dto;

import com.calling.agent_server.call.entity.CallLog;
import com.calling.agent_server.call.enums.CallStatus;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record UpdatedCallResponse(
        UUID callId, UUID tenantId, UUID agentId, String callSid, CallStatus status,
        Instant startedAt, Instant answeredAt, Instant endedAt, BigDecimal durationSeconds,
        String outcome, String failureReason, JsonNode metadata, String callJsonBucket, String callJsonStorageKey
) {
    public static UpdatedCallResponse from(CallLog call) {
        return new UpdatedCallResponse(call.getId(), call.getTenant().getId(), call.getAgent().getId(),
                call.getCallSid(), call.getStatus(), call.getStartedAt(), call.getAnsweredAt(), call.getEndedAt(),
                call.getDurationSeconds(), call.getOutcome(), call.getFailureReason(), call.getMetadata(),
                call.getCallJsonBucket(), call.getCallJsonStorageKey());
    }
}
