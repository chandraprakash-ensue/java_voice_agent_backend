package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.entity.CallRecording;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CallRecordingRepository extends JpaRepository<CallRecording, UUID> {
    org.springframework.data.domain.Page<CallRecording> findByCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNull(UUID tenantId, org.springframework.data.domain.Pageable page);
    org.springframework.data.domain.Page<CallRecording> findByCallLog_IdAndDeletedAtIsNull(UUID callId, org.springframework.data.domain.Pageable page);

    Optional<CallRecording> findByRecordingSid(String recordingSid);


    List<CallRecording> findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(
            UUID callId, UUID tenantId);

    Optional<CallRecording> findByIdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNull(
            UUID recordingId, UUID tenantId);
}
