package com.calling.agent_server.call.dto;

import com.calling.agent_server.call.entity.CallTranscriptLine;
import com.calling.agent_server.call.enums.CallTranscriptRole;
import java.time.Instant;
import java.util.UUID;

public record TranscriptLineResponse(UUID id, UUID callId, int seq, CallTranscriptRole role, String content,
                                     Long offsetMs, Instant createdAt) {
    public static TranscriptLineResponse from(CallTranscriptLine line) {
        return new TranscriptLineResponse(line.getId(), line.getCallLog().getId(), line.getSeq(),
                line.getRole(), line.getContent(), line.getOffsetMs(), line.getCreatedAt());
    }
}
