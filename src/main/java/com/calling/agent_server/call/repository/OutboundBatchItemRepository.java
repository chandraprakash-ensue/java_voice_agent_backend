package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.entity.OutboundBatchItem;
import com.calling.agent_server.call.entity.OutboundBatchItem.State;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OutboundBatchItemRepository extends JpaRepository<OutboundBatchItem, UUID> {
    List<OutboundBatchItem> findByTenantIdAndBatchIdOrderByPosition(UUID tenant, UUID batch);
    Optional<OutboundBatchItem> findByTenantIdAndCallId(UUID tenant, UUID call);
    long countByTenantIdAndState(UUID tenant, State state);
}
