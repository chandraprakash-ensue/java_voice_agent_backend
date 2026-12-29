package com.calling.agent_server.wallet.dto;

import jakarta.validation.constraints.*;
import com.calling.agent_server.wallet.service.WalletService;

import java.math.BigDecimal;

public record WalletCreditRequest(
        @NotNull @Positive @Digits(integer = 16, fraction = 0)
        @Max(WalletService.MAX_BALANCE_MINOR) BigDecimal amountMinor
) {
}
