package com.calling.agent_server.wallet.dto;

import java.time.Instant;

public record WalletPricingResponse(
        boolean enabled,
        String currency,
        Long ratePerMinuteMinor,
        int maxCallSeconds,
        boolean overridden,
        boolean currencyLocked,
        Instant updatedAt
) {
}
