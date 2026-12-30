package com.calling.agent_server.plan.dto;

import com.calling.agent_server.wallet.service.WalletService;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record CreatePlanRequest(
        @NotBlank @Size(min = 1, max = 60) String name,
        @NotBlank @Size(min = 1, max = 240) String description,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull @Positive @Digits(integer = 16, fraction = 0) @Max(WalletService.MAX_BALANCE_MINOR) BigDecimal priceMinor,
        @NotNull @Positive @Digits(integer = 16, fraction = 0) @Max(WalletService.MAX_BALANCE_MINOR) BigDecimal credits,
        @NotNull @Positive @Digits(integer = 16, fraction = 0) @Max(WalletService.MAX_BALANCE_MINOR) BigDecimal walletCreditMinor,
        @Positive @Digits(integer = 10, fraction = 0) @Max(1_000_000_000) BigDecimal ratePerMinuteMinor,
        @Positive @Digits(integer = 5, fraction = 0) @Max(14400) BigDecimal maxCallSeconds,
        Boolean featured
) {
    public CreatePlanRequest {
        if (name != null) name = name.strip();
        if (description != null) description = description.strip();
    }
}
