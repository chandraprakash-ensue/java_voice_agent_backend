package com.calling.agent_server.call.dto;

import com.calling.agent_server.call.enums.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public final class CallHistory {
    private CallHistory() {}

    public record Filters(UUID agentId, CallStatus status, CallDirection direction,
                          LocalDate fromDate, LocalDate toDate, String search) {}

    public record Entry(UUID callId, UUID agentId, String agentTitle, String callSid,
                        String fromNumber, String toNumber, String customerName, String companyName,
                        String direction, String status, Instant startedAt, Instant answeredAt, Instant endedAt,
                        Instant createdAt, BigDecimal durationSeconds, int turnCount, BigDecimal avgResponseSeconds,
                        BigDecimal avgRouteMs, String outcome, String failureReason, UUID recordingId,
                        String currency, Long heldMinor, Long chargedMinor, Long ratePerMinuteMinor,
                        Integer maxCallSeconds) {}

    public record Details(Entry call, List<RecordingResponse> recordings) {}

    public record Summary(long totalCalls, long completedCalls, long connectedCalls, long failedCalls,
                          BigDecimal totalDurationSeconds, BigDecimal averageDurationSeconds,
                          BigDecimal averageResponseSeconds, BigDecimal averageRouteMs) {}

    public record Playback(String url, int expiresIn) {
        @Override public String toString() { return "Playback[redacted]"; }
    }
}
