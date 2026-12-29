package com.calling.agent_server.wallet.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record WalletSettingsRequest(
        @NotNull Boolean enabled,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull @Positive @Digits(integer = 10, fraction = 0) @Max(1_000_000_000) BigDecimal ratePerMinuteMinor,
        @NotNull @Positive @Digits(integer = 5, fraction = 0) @Max(14400) BigDecimal maxCallSeconds
) {
}
