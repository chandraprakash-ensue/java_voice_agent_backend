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
import java.util.Optional;
import java.util.UUID;

public interface CallLogRepository extends JpaRepository<CallLog, UUID> {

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
