package com.calling.agent_server.call.dto;

import com.calling.agent_server.call.enums.CallStatus;

import java.util.UUID;

public record InternalCallIdentityResponse(
        UUID callId,
        UUID tenantId,
        UUID agentId,
        String callSid,
        CallStatus status
) {
}
