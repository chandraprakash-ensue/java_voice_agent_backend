package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.entity.OutboundBatch;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OutboundBatchRepository extends JpaRepository<OutboundBatch, UUID> {
    Optional<OutboundBatch> findByTenantIdAndIdempotencyKey(UUID tenant, String key);
    Optional<OutboundBatch> findByTenantIdAndId(UUID tenant, UUID id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<OutboundBatch> findLockedByTenantIdAndId(UUID tenant, UUID id);
    Page<OutboundBatch> findByTenantIdOrderByCreatedAtDescIdDesc(UUID tenant, Pageable page);

    @Query(value = """
        SELECT b.tenant_id AS "tenantId", b.id AS "batchId"
        FROM voice_agent_platform.outbound_batches b
        WHERE b.status IN ('QUEUED','RUNNING')
          AND NOT EXISTS (SELECT 1 FROM voice_agent_platform.wallet_holds h
                          WHERE h.tenant_id=b.tenant_id AND h.settled_at IS NULL)
          AND NOT EXISTS (SELECT 1 FROM voice_agent_platform.outbound_batches older
                          WHERE older.tenant_id=b.tenant_id AND older.status IN ('QUEUED','RUNNING')
                            AND (older.created_at,older.id)<(b.created_at,b.id))
        ORDER BY (SELECT max(i.admitted_at) FROM voice_agent_platform.outbound_batch_items i
                  WHERE i.tenant_id=b.tenant_id) NULLS FIRST, b.created_at, b.id
        LIMIT 100
        """, nativeQuery = true)
    List<Candidate> candidates();

    @Query(value = """
        SELECT b.tenant_id AS "tenantId", b.id AS "batchId"
        FROM voice_agent_platform.outbound_batches b
        JOIN voice_agent_platform.outbound_batch_items i ON i.tenant_id=b.tenant_id AND i.batch_id=b.id
        JOIN voice_agent_platform.wallet_holds h ON h.call_id=i.call_id AND h.tenant_id=b.tenant_id
        JOIN voice_agent_platform.call_logs c ON c.id=h.call_id AND c.tenant_id=h.tenant_id
        WHERE i.state='ADMITTED' AND h.settled_at IS NULL AND b.status='RUNNING'
          AND (h.created_at + (h.max_seconds + 90) * interval '1 second' < :now
               OR (c.status='QUEUED' AND h.created_at + interval '60 seconds' < :now))
        LIMIT 100
        """, nativeQuery = true)
    List<Candidate> overdue(java.time.Instant now);

    interface Candidate {
        UUID getTenantId();
        UUID getBatchId();
    }

    Optional<OutboundBatch> findFirstByTenantIdAndRequestHashAndFinishedAtIsNull(UUID tenant, String hash);
}
