package com.calling.agent_server.wallet.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record TenantPricingRequest(
        @NotNull @Positive @Digits(integer = 10, fraction = 0) @Max(1_000_000_000) BigDecimal ratePerMinuteMinor,
        @NotNull @Positive @Digits(integer = 5, fraction = 0) @Max(14400) BigDecimal maxCallSeconds
) {
}
