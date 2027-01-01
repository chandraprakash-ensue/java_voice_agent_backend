package com.calling.agent_server.call.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;

public record BatchRequest(
        @NotNull UUID agentId,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @Positive @Max(9007199254740991L) long maxSpendMinor,
        @Positive long expectedRatePerMinuteMinor,
        @Positive @Max(14400) int expectedMaxCallSeconds,
        @NotEmpty @Size(max = 100) List<@NotNull @Valid Target> targets
) {
    public record Target(@NotNull @Pattern(regexp = "\\+[1-9][0-9]{6,14}") String toNumber,
                         @Size(max = 200) String customerName,
                         @Size(max = 200) String companyName) {
        public InitiateCallRequest request(UUID agentId) {
            return new InitiateCallRequest(agentId, toNumber, clean(customerName), clean(companyName));
        }

        private String clean(String value) {
            return value == null || value.isBlank() ? null : value.strip();
        }
    }

    public record Action(@NotNull @PositiveOrZero Long version, Long expectedRatePerMinuteMinor,
                         Integer expectedMaxCallSeconds, String runtimeFingerprint) {}
}
