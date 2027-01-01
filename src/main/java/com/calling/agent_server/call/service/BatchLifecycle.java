package com.calling.agent_server.call.service;

import com.calling.agent_server.call.entity.CallLog;
import com.calling.agent_server.call.entity.OutboundBatch.Reason;
import com.calling.agent_server.call.entity.OutboundBatchItem.State;
import com.calling.agent_server.call.enums.CallDirection;
import com.calling.agent_server.call.repository.*;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.wallet.service.WalletService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class BatchLifecycle {
    private final TenantRepository tenants;
    private final OutboundBatchRepository batches;
    private final OutboundBatchItemRepository items;
    private final WorkerCapacityRepository capacity;
    private final WalletService wallet;

    public BatchLifecycle(TenantRepository tenants, OutboundBatchRepository batches, OutboundBatchItemRepository items,
                          WorkerCapacityRepository capacity, WalletService wallet) {
        this.tenants = tenants;
        this.batches = batches;
        this.items = items;
        this.capacity = capacity;
        this.wallet = wallet;
    }

    // The caller already owns the call lock. No provider I/O occurs here.
    public void settle(CallLog call, boolean uncertain) {
        if (call.getDirection() != CallDirection.OUTBOUND || !wallet.hasOpenHold(call.getId())) return;
        var tenant = call.getTenant().getId();
        tenants.findByIdForUpdate(tenant).orElseThrow();
        var item = items.findByTenantIdAndCallId(tenant, call.getId()).orElse(null);
        var batch = item == null ? null : batches.findLockedByTenantIdAndId(tenant, item.getBatchId()).orElseThrow();
        var slot = capacity.findLockedByActiveCallId(call.getId());
        wallet.settle(call);
        if (wallet.hasOpenHold(call.getId())) {
            if (batch != null && uncertain) batch.pause(Reason.RECONCILIATION);
            return;
        }
        slot.ifPresent(s -> s.release());
        if (batch != null && item.getState() == State.ADMITTED) {
            item.finish();
            batch.settled(items.findByTenantIdAndBatchIdOrderByPosition(tenant, batch.getId())
                    .stream().anyMatch(i -> i.getState() == State.WAITING));
        }
    }
}
