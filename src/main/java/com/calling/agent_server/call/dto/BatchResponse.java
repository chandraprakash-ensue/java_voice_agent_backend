package com.calling.agent_server.call.dto;

import com.calling.agent_server.call.entity.OutboundBatch;
import com.calling.agent_server.call.entity.OutboundBatchItem;
import java.time.Instant;
import java.util.UUID;

public record BatchResponse(UUID batchId, UUID agentId, OutboundBatch.Status status, OutboundBatch.Reason pauseReason,
                            long version, Instant createdAt, String currency, long maxSpendMinor,
                            long chargedMinor, long heldMinor, long remainingBudgetMinor,
                            int total, int waiting, int admitted, int finished, int canceled,
                            long ratePerMinuteMinor, int maxCallSeconds, String runtimeFingerprint) {
    public record Item(int position, String toNumber, OutboundBatchItem.State state, UUID callId,
                       String callStatus, Long chargedMinor, Long heldMinor, Long ratePerMinuteMinor,
                       Integer maxCallSeconds) {}
}
