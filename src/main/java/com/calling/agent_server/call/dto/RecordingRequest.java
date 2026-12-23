package com.calling.agent_server.call.dto;

import com.calling.agent_server.call.enums.CallRecordingStatus;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public record RecordingRequest(
        String storageBucket, String storageKey,
        @Size(max = 100) String contentType, @PositiveOrZero Long sizeBytes,
        @PositiveOrZero BigDecimal durationSeconds, @NotNull CallRecordingStatus status
) {}
