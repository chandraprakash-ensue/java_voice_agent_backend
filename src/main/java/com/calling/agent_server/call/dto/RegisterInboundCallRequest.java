package com.calling.agent_server.call.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;

public record RegisterInboundCallRequest(
        @NotBlank @Pattern(regexp = "CA[0-9a-fA-F]{32}", message = "Invalid Twilio CallSid")
        String callSid,

        @NotBlank @Pattern(regexp = "INBOUND", message = "Direction must be INBOUND")
        @Schema(allowableValues = "INBOUND")
        String direction,

        @NotBlank @Pattern(regexp = "AC[0-9a-fA-F]{32}", message = "Invalid Twilio account SID")
        String twilioAccountSid,

        @Schema(description = "Caller number or anonymous caller value, if provided by Twilio")
        String fromNumber,

        @NotBlank @Pattern(regexp = "\\+[1-9][0-9]{1,14}", message = "Called number must be E.164")
        String toNumber,

        @NotNull
        Instant startedAt
) {
}
