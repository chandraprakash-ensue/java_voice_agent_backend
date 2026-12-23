package com.calling.agent_server.call.dto;

import com.calling.agent_server.call.entity.CallRecording;
import com.calling.agent_server.call.enums.CallRecordingStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RecordingResponse(UUID recordingId, UUID callId, String recordingSid, CallRecordingStatus status,
                                String contentType, Long sizeBytes, BigDecimal durationSeconds, Instant createdAt) {
    public static RecordingResponse from(CallRecording recording) {
        return new RecordingResponse(recording.getId(), recording.getCallLog().getId(), recording.getRecordingSid(),
                recording.getStatus(), recording.getContentType(), recording.getSizeBytes(),
                recording.getDurationSeconds(), recording.getCreatedAt());
    }
}
