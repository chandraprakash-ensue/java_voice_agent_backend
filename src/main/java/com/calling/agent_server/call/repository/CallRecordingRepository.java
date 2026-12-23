package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.entity.CallRecording;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CallRecordingRepository extends JpaRepository<CallRecording, UUID> {
    Optional<CallRecording> findByRecordingSid(String recordingSid);


    List<CallRecording> findAllByCallLog_IdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(
            UUID callId, UUID tenantId);

    Optional<CallRecording> findByIdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNull(
            UUID recordingId, UUID tenantId);
}
