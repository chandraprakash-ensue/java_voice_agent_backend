package com.calling.agent_server.agent.dto;

import com.calling.agent_server.agent.enums.AgentStatus;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record AgentResponse(
        UUID agentId,
        UUID tenantId,
        String title,
        String systemPrompt,
        String openingMessage,
        JsonNode settings,
        AgentStatus status,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt,
        String provisioningStatus,
        Instant lastSyncedAt,
        boolean outboundReady
        ) {
}
