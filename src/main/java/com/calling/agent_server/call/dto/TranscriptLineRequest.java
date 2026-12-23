package com.calling.agent_server.call.dto;

import com.calling.agent_server.call.enums.CallTranscriptRole;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record TranscriptLineRequest(@NotNull CallTranscriptRole role, @NotBlank String content,
                                    @PositiveOrZero Long offsetMs) {}
