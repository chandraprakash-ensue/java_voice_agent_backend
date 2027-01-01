package com.calling.agent_server.call.service;

import com.calling.agent_server.call.repository.CallLogRepository;
import com.calling.agent_server.call.enums.CallStatus;
import com.calling.agent_server.wallet.service.WalletService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.UUID;

@Service
public class DispatchClaims {
    private final CallLogRepository calls;
    private final WalletService wallet;
    private final BatchLifecycle lifecycle;

    public DispatchClaims(CallLogRepository calls, WalletService wallet, BatchLifecycle lifecycle) {
        this.calls = calls;
        this.wallet = wallet;
        this.lifecycle = lifecycle;
    }

    @Transactional
    public UUID claim(CallLogRepository.PendingOutbound pending) {
        var call = calls.findLockedByIdAndTenant_IdAndDeletedAtIsNull(pending.getId(), pending.getTenantId()).orElse(null);
        if (call == null || call.getStatus() != CallStatus.QUEUED || !wallet.hasOpenHold(call.getId())) return null;
        var data = (ObjectNode) call.getMetadata().deepCopy();
        long now = Instant.now().toEpochMilli();
        if (!data.path("outboundDispatchPending").asBoolean() || data.path("outboundLeaseUntil").asLong() > now) return null;
        int attempts = data.path("outboundAttempts").asInt();
        if (attempts >= 5) {
            data.put("outboundDispatchPending", false);
            call.setMetadata(data);
            lifecycle.settle(call, true);
            return null;
        }
        UUID token = UUID.randomUUID();
        data.put("outboundClaim", token.toString());
        data.put("outboundLeaseUntil", now + 30000L * (1L << attempts));
        data.put("outboundAttempts", attempts + 1);
        call.setMetadata(data);
        return token;
    }

    @Transactional
    public void complete(CallLogRepository.PendingOutbound pending, UUID token, boolean acknowledged) {
        var call = calls.findLockedByIdAndTenant_IdAndDeletedAtIsNull(pending.getId(), pending.getTenantId()).orElse(null);
        if (call == null || !call.getMetadata().path("outboundClaim").asText().equals(token.toString())) return;
        var data = (ObjectNode) call.getMetadata().deepCopy();
        data.put("outboundDispatchPending", false);
        data.remove("outboundClaim");
        call.setMetadata(data);
        if (!acknowledged) lifecycle.settle(call, true);
    }
}
