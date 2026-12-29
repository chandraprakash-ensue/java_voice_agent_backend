package com.calling.agent_server.wallet.dto;

import java.time.Instant;
import java.util.UUID;

public record WalletTransactionResponse(
        UUID id,
        String kind,
        long amountMinor,
        UUID callId,
        Instant createdAt
) {
}
