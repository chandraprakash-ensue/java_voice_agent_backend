package com.calling.agent_server.call.dto;

import com.calling.agent_server.call.enums.CallStatus;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.Instant;

public record UpdateCallRequest(
        @Pattern(regexp = "CA[0-9a-fA-F]{32}") String callSid,
        CallStatus status,
        Instant startedAt,
        Instant answeredAt,
        Instant endedAt,
        @PositiveOrZero BigDecimal durationSeconds,
        String outcome,
        String failureReason,
        ObjectNode metadata,
        @PositiveOrZero Long providerSequence,
        String callJsonBucket,
        String callJsonStorageKey
) {}
