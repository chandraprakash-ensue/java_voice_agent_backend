package com.calling.agent_server.wallet.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

public record WalletTransactionResponse(
        UUID id,
        String kind,
        long amountMinor,
        UUID callId,
        Instant createdAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String source,
        @JsonInclude(JsonInclude.Include.NON_NULL) String reference,
        @JsonInclude(JsonInclude.Include.NON_NULL) UUID creditedBy
) {
}
