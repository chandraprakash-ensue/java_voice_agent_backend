package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.entity.CallLog;
import com.calling.agent_server.call.enums.CallDirection;
import com.calling.agent_server.call.enums.CallStatus;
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

public interface CallLogRepository extends JpaRepository<CallLog, UUID>, CallHistoryQueries {
    boolean existsByAgent_IdAndDirectionAndDeletedAtIsNullAndStatusIn(
            UUID agentId, CallDirection direction, Collection<CallStatus> statuses);

    default boolean hasActiveOutbound(UUID agentId) {
        return existsByAgent_IdAndDirectionAndDeletedAtIsNullAndStatusIn(agentId, CallDirection.OUTBOUND,
                List.of(CallStatus.QUEUED, CallStatus.IN_PROGRESS, CallStatus.RINGING, CallStatus.CONNECTED));
    }

    @Query(value = """
            SELECT * FROM voice_agent_platform.call_logs
            WHERE tenant_id = :tenantId AND direction = 'OUTBOUND'
            AND jsonb_extract_path_text(metadata, 'outboundIdempotencyKey') = :key
            """, nativeQuery = true)
    Optional<CallLog> findOutboundByKey(UUID tenantId, String key);

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM voice_agent_platform.wallet_holds h
            JOIN voice_agent_platform.call_logs c ON c.id=h.call_id AND c.tenant_id=h.tenant_id
            WHERE h.settled_at IS NULL AND c.metadata ->> 'outboundWorkerId'=:worker)
            """, nativeQuery = true)
    boolean hasOpenWorkerHold(String worker);

    List<CallLog> findByTenant_IdAndIdIn(UUID tenantId, Collection<UUID> ids);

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
        Integer getMaxDurationSeconds();
    }

    @Query(value = """
            SELECT c.id, c.tenant_id AS "tenantId", c.agent_id AS "agentId",
                   metadata ->> 'outboundWorkerId' AS "workerId", from_number AS "fromNumber",
                   to_number AS "toNumber", customer_name AS "customerName", company_name AS "companyName",
                   CAST(metadata -> 'outboundRuntime' AS text) AS "runtime",
                   h.max_seconds AS "maxDurationSeconds"
            FROM voice_agent_platform.call_logs c
            JOIN voice_agent_platform.wallet_holds h ON h.call_id=c.id AND h.tenant_id=c.tenant_id
            WHERE direction = 'OUTBOUND' AND deleted_at IS NULL
            AND h.settled_at IS NULL AND c.status = 'QUEUED'
            AND metadata ->> 'outboundDispatchPending' = 'true'
            ORDER BY c.created_at, c.id LIMIT 20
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

    long countByCallSid(String callSid);

    long countByTenant_Id(UUID tenantId);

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
