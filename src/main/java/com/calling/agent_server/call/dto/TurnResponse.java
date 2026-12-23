package com.calling.agent_server.call.dto;

import com.calling.agent_server.call.entity.CallTurn;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TurnResponse(
        UUID id, UUID callId, int turnIndex, String userText, String agentText, String intent,
        String nodeBefore, String nodeAfter, BigDecimal responseSeconds, BigDecimal routeMs,
        boolean interrupted, Instant createdAt
) {
    public static TurnResponse from(CallTurn turn) {
        return new TurnResponse(turn.getId(), turn.getCallLog().getId(), turn.getTurnIndex(),
                turn.getUserText(), turn.getAgentText(), turn.getIntent(), turn.getNodeBefore(), turn.getNodeAfter(),
                turn.getResponseSeconds(), turn.getRouteMs(), turn.isInterrupted(), turn.getCreatedAt());
    }
}
