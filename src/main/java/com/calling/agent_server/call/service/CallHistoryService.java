package com.calling.agent_server.call.service;

import com.calling.agent_server.call.dto.*;
import com.calling.agent_server.call.dto.CallHistory.*;
import com.calling.agent_server.call.entity.*;
import com.calling.agent_server.call.enums.CallRecordingStatus;
import com.calling.agent_server.call.repository.*;
import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import com.calling.agent_server.wallet.service.WalletService;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import java.util.*;

@Service
@Transactional(readOnly = true)
@PreAuthorize("hasAnyRole('TENANT_ADMIN','SUPER_ADMIN')")
public class CallHistoryService {
    private final UserRepository users;
    private final TenantRepository tenants;
    private final CallLogRepository calls;
    private final CallRecordingRepository recordings;
    private final CallTranscriptLineRepository lines;
    private final CallTurnRepository turns;
    private final CallStorage storage;
    private final CallObjectStore objects;
    private final WalletService wallet;
    public CallHistoryService(UserRepository users, TenantRepository tenants, CallLogRepository calls,
                              CallRecordingRepository recordings, CallTranscriptLineRepository lines,
                              CallTurnRepository turns, CallStorage storage,
                              CallObjectStore objects, WalletService wallet) {
        this.users = users;
        this.tenants = tenants;
        this.calls = calls;
        this.recordings = recordings;
        this.lines = lines;
        this.turns = turns;
        this.storage = storage;
        this.objects = objects;
        this.wallet = wallet;
    }

    private UUID scope(UUID tenant) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        var role = tenant == null ? Role.TENANT_ADMIN : Role.SUPER_ADMIN;
        var user = users.findById(UUID.fromString(auth.getName()))
                .filter(u -> u.isEnabled() && u.getRole() == role)
                .orElseThrow(() -> new AccessDeniedException("Account unavailable"));
        if (tenant != null) {
            if (!tenants.existsById(tenant)) throw missing();
            return tenant;
        }
        if (user.getTenant() == null || user.getTenant().getStatus() != TenantStatus.ACTIVE) {
            throw new AccessDeniedException("Inactive tenant");
        }
        return user.getTenant().getId();
    }

    private ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource unavailable");
    }

    private CallLog call(UUID tenant, UUID id) {
        return calls.findByIdAndTenant_IdAndDeletedAtIsNull(id, scope(tenant)).orElseThrow(this::missing);
    }

    private PageRequest page(int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page");
        }
        return PageRequest.of(page, size);
    }

    public PageResponse<Entry> list(UUID tenant, Filters filters, int page, int size) {
        return PageResponse.from(calls.list(scope(tenant), filters, page(page, size)));
    }

    public Summary summary(UUID tenant, Filters filters) {
        return calls.summary(scope(tenant), filters);
    }

    public Details detail(UUID tenant, UUID id) {
        return new Details(calls.detail(scope(tenant), id), recordingPage(id, 0, 100).content());
    }

    public PageResponse<TurnResponse> turns(UUID tenant, UUID id, int page, int size) {
        call(tenant, id);
        return PageResponse.from(turns.findByCallLog_IdOrderByTurnIndexAsc(id, page(page, size)).map(TurnResponse::from));
    }

    public List<TranscriptLineResponse> lines(UUID tenant, UUID id, int afterSeq, int limit) {
        call(tenant, id);
        if (afterSeq < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return lines.findByCallLog_IdAndSeqGreaterThanOrderBySeqAsc(id, afterSeq, page(0,limit))
                .stream().map(TranscriptLineResponse::from).toList();
    }

    public PageResponse<RecordingResponse> recordings(UUID tenant, UUID id, int page, int size) {
        if (id == null) {
            var result = recordings.findByCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNull(
                    scope(tenant), recordingOrder(page, size));
            return PageResponse.from(result.map(RecordingResponse::from));
        }
        call(tenant, id);
        return recordingPage(id, page, size);
    }

    private PageRequest recordingOrder(int page, int size) {
        return page(page,size).withSort(Sort.by("createdAt","id").descending());
    }

    private PageResponse<RecordingResponse> recordingPage(UUID id, int page, int size) {
        return PageResponse.from(recordings.findByCallLog_IdAndDeletedAtIsNull(id, recordingOrder(page,size))
                .map(RecordingResponse::from));
    }

    private CallRecording recording(CallLog call, UUID id) {
        return recordings.findByIdAndCallLog_Tenant_IdAndCallLog_DeletedAtIsNullAndDeletedAtIsNull(id,call.getTenant().getId())
                .filter(r -> r.getCallLog().getId().equals(call.getId())).orElseThrow(this::missing);
    }

    public Playback playback(UUID tenant, UUID id, UUID recordingId) {
        var call = call(tenant,id);
        var recording = recording(call,recordingId);
        if (recording.getStatus() != CallRecordingStatus.AVAILABLE) throw missing();
        storage.validateRecording(call,recording.getRecordingSid(),recording.getStorageBucket(),recording.getStorageKey());
        return new Playback(objects.playbackUrl(recording.getStorageBucket(), recording.getStorageKey()), objects.ttl());
    }

    public List<String> archivedTranscript(UUID tenant, UUID id) {
        CallLog call = call(tenant, id);
        if (call.getCallJsonStorageKey() == null) return List.of();
        storage.validateJson(call, call.getCallJsonBucket(), call.getCallJsonStorageKey());
        JsonNode archive = objects.readArchive(call.getCallJsonBucket(), call.getCallJsonStorageKey());
        if (archive == null || !call.getId().toString().equals(archive.path("callId").asString())
                || !call.getTenant().getId().toString().equals(archive.path("tenantId").asString())
                || !call.getAgent().getId().toString().equals(archive.path("agentId").asString())
                || !archive.path("transcript").isArray()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Invalid call archive");
        }
        List<String> result = new ArrayList<>();
        for (JsonNode line : archive.path("transcript")) {
            if (line.path("ignored").asBoolean(false) || "clip".equals(line.path("source").asString())
                    || !line.path("text").isString() || line.path("text").asString().isBlank()) continue;
            String role = switch (line.path("role").asString()) {
                case "user" -> "USER";
                case "assistant" -> "AGENT";
                default -> null;
            };
            if (role != null) result.add(role + ": " + line.path("text").asString());
        }
        return result;
    }

    @PreAuthorize("hasRole('TENANT_ADMIN')")
    @Transactional
    public void delete(UUID id, UUID recordingId) {
        var call = calls.findLockedByIdAndTenant_IdAndDeletedAtIsNull(id,scope(null)).orElseThrow(this::missing);
        if (recordingId == null) {
            if (wallet.hasOpenHold(id)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Call wallet hold is still open");
            }
            call.markDeleted();
        } else {
            recording(call, recordingId).markDeleted();
        }
    }
}
