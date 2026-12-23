package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.entity.CallTranscriptLine;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CallTranscriptLineRepository extends JpaRepository<CallTranscriptLine, UUID> {
    Optional<CallTranscriptLine> findByCallLog_IdAndSeq(UUID callId, int seq);


    List<CallTranscriptLine> findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullOrderBySeqAsc(
            UUID callId, UUID tenantId);
}
