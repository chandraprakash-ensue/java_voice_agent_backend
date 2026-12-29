package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.entity.CallLog;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CallLogRepository extends JpaRepository<CallLog, UUID> {
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM voice_agent_platform.call_logs
            WHERE agent_id = :agentId AND direction = 'OUTBOUND' AND deleted_at IS NULL
            AND status IN ('QUEUED','IN_PROGRESS','RINGING','CONNECTED'))
            """, nativeQuery = true)
    boolean hasActiveOutbound(UUID agentId);
    @Query(value = "SELECT status FROM voice_agent_platform.tenants WHERE id = :tenantId FOR UPDATE", nativeQuery = true)
    String lockTenantStatus(UUID tenantId);

    @Query(value = """
            SELECT * FROM voice_agent_platform.call_logs
            WHERE tenant_id = :tenantId AND direction = 'OUTBOUND'
            AND jsonb_extract_path_text(metadata, 'outboundIdempotencyKey') = :key
            """, nativeQuery = true)
    Optional<CallLog> findOutboundByKey(UUID tenantId, String key);

    interface PendingOutbound {
        UUID getId();
        UUID getTenantId();
        UUID getAgentId();
        String getWorkerId();
        String getFromNumber();
        String getToNumber();
        String getCustomerName();
        String getCompanyName();
        String getRuntime();
    }

    @Query(value = """
            SELECT id, tenant_id AS "tenantId", agent_id AS "agentId",
                   metadata ->> 'outboundWorkerId' AS "workerId", from_number AS "fromNumber",
                   to_number AS "toNumber", customer_name AS "customerName", company_name AS "companyName",
                   CAST(metadata -> 'outboundRuntime' AS text) AS "runtime"
            FROM voice_agent_platform.call_logs
            WHERE direction = 'OUTBOUND' AND deleted_at IS NULL
            AND metadata ->> 'outboundDispatchPending' = 'true'
            ORDER BY created_at, id LIMIT 20
            """, nativeQuery = true)
    List<PendingOutbound> findPendingOutbound();

    @Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query(value = """
            UPDATE voice_agent_platform.call_logs
            SET metadata = jsonb_set(metadata, '{outboundDispatchPending}', 'false')
            WHERE id = :id AND direction = 'OUTBOUND'
            """, nativeQuery = true)
    void acknowledgeOutbound(UUID id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<CallLog> findLockedByIdAndTenant_IdAndDeletedAtIsNull(UUID callId, UUID tenantId);


    Page<CallLog> findAllByTenant_IdAndDeletedAtIsNull(UUID tenantId, Pageable pageable);

    Page<CallLog> findAllByTenant_IdAndAgent_IdAndDeletedAtIsNull(UUID tenantId, UUID agentId, Pageable pageable);

    Optional<CallLog> findByIdAndTenant_IdAndDeletedAtIsNull(UUID callId, UUID tenantId);

    // Global SID lookup is used only to detect registration conflicts, including deleted calls.
    Optional<CallLog> findByCallSid(String callSid);

    Optional<CallLog> findByCallSidAndAgent_IdInAndDeletedAtIsNull(String callSid, Collection<UUID> agentIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<CallLog> findByIdAndAgent_IdInAndDeletedAtIsNull(UUID callId, Collection<UUID> agentIds);

    // The unique call_sid constraint makes concurrent registration atomic. V7 supplies ID and timestamp defaults.
    @Modifying
    @Query(value = """
            INSERT INTO voice_agent_platform.call_logs
                (tenant_id, agent_id, call_sid, from_number, to_number, direction, started_at, metadata)
            VALUES (:tenantId, :agentId, :callSid, :fromNumber, :toNumber, 'INBOUND', :startedAt,
                jsonb_build_object('twilioAccountSid', CAST(:twilioAccountSid AS text)))
            ON CONFLICT (call_sid) DO NOTHING
            """, nativeQuery = true)
    int insertInboundIfAbsent(@Param("tenantId") UUID tenantId,
                              @Param("agentId") UUID agentId,
                              @Param("callSid") String callSid,
                              @Param("fromNumber") String fromNumber,
                              @Param("toNumber") String toNumber,
                              @Param("startedAt") Instant startedAt,
                              @Param("twilioAccountSid") String twilioAccountSid);
}
