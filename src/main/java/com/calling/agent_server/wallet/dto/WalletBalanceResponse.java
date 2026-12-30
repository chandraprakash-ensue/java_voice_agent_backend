package com.calling.agent_server.wallet.dto;

public record WalletBalanceResponse(
        boolean enabled,
        String currency,
        long balanceMinor,
        long reservedMinor,
        long availableMinor,
        Long ratePerMinuteMinor,
        Integer maxCallSeconds,
        Long maxCallCostMinor,
        String planName,
        String trialStatus,
        Integer agentLimit,
        String reviewStatus,
        String tenantStatus
) {
}
