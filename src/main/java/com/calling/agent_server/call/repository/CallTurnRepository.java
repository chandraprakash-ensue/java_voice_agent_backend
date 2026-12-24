package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.entity.CallTurn;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.math.BigDecimal;
import java.util.Optional;

import java.util.List;
import java.util.UUID;

public interface CallTurnRepository extends JpaRepository<CallTurn, UUID> {
    org.springframework.data.domain.Page<CallTurn> findByCallLog_IdOrderByTurnIndexAsc(UUID callId, org.springframework.data.domain.Pageable page);

    Optional<CallTurn> findByCallLog_IdAndTurnIndex(UUID callId, int turnIndex);

    interface Metrics {
        int getTurnCount();
        BigDecimal getAvgResponseSeconds();
        BigDecimal getAvgRouteMs();
    }

    // The voice pipeline uses zero for unavailable latency measurements.
    @Query(value = """
            SELECT count(*) AS "turnCount", avg(nullif(response_seconds, 0)) AS "avgResponseSeconds",
                   avg(nullif(route_ms, 0)) AS "avgRouteMs"
            FROM voice_agent_platform.call_turns WHERE call_id = :callId
            """, nativeQuery = true)
    Metrics metrics(UUID callId);


    List<CallTurn> findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullOrderByTurnIndexAsc(
            UUID callId, UUID tenantId);
}
