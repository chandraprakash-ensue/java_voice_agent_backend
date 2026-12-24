package com.calling.agent_server.call.service;

import com.calling.agent_server.call.dto.*;
import com.calling.agent_server.call.dto.CallHistory.*;
import com.calling.agent_server.call.entity.*;
import com.calling.agent_server.call.enums.CallRecordingStatus;
import com.calling.agent_server.call.enums.CallDirection;
import com.calling.agent_server.call.repository.*;
import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.config.InternalWorkerRegistry;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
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
    private final CallHistoryQueries queries;
    private final CallStorage storage;
    private final InternalWorkerRegistry workers;
    // The private Uvicorn listener handles HTTP/1.1. Avoid a cleartext HTTP/2 upgrade losing the POST body.
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3)).build();
    private final JsonMapper json = JsonMapper.builder().build();
    @Value("${HISTORY_SIGNER_URL:}") private String signer;
    @Value("${JAVA_DISPATCH_TOKEN:}") private String token;
    @Value("${PLAYBACK_TTL_SECONDS:120}") private int ttl;

    public CallHistoryService(UserRepository users, TenantRepository tenants, CallLogRepository calls,
                              CallRecordingRepository recordings, CallTranscriptLineRepository lines,
                              CallTurnRepository turns, CallHistoryQueries queries, CallStorage storage,
                              InternalWorkerRegistry workers) {
        this.users = users;
        this.tenants = tenants;
        this.calls = calls;
        this.recordings = recordings;
        this.lines = lines;
        this.turns = turns;
        this.queries = queries;
        this.storage = storage;
        this.workers = workers;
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
        return PageResponse.from(queries.list(scope(tenant), filters, page(page, size)));
    }

    public Summary summary(UUID tenant, Filters filters) {
        return queries.summary(scope(tenant), filters);
    }

    public Details detail(UUID tenant, UUID id) {
        return new Details(queries.detail(scope(tenant), id), recordingPage(id, 0, 100).content());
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
        String signerBase = signer;
        if (call.getDirection() == CallDirection.OUTBOUND) {
            signerBase = workers.outboundRoute(call.getTenant().getId(), call.getAgent().getId())
                    .map(route -> route.workerUrl().toString().replaceFirst("/+$", ""))
                    .orElse(signer);
        }
        if (token.length() < 32 || signerBase.isBlank() || ttl < 1 || ttl > 300) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        var body = Map.of("tenantId",call.getTenant().getId(),"agentId",call.getAgent().getId(),"callId",id,
                "recordingSid",recording.getRecordingSid(),"bucket",recording.getStorageBucket(),
                "key",recording.getStorageKey(),"expiresIn",ttl);
        try {
            var request = HttpRequest.newBuilder(URI.create(signerBase + "/internal/playback"))
                    .timeout(Duration.ofSeconds(5)).header("Authorization","Bearer " + token)
                    .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            var result = client.send(request,HttpResponse.BodyHandlers.ofString());
            if (result.statusCode() == 200) {
                var playback = json.readValue(result.body(), Playback.class);
                if (playback.url().startsWith("https://") && playback.expiresIn() > 0 && playback.expiresIn() <= ttl) return playback;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException | RuntimeException ignored) {
            // Keep provider errors and signed URLs out of API responses.
        }
        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Playback unavailable");
    }

    @PreAuthorize("hasRole('TENANT_ADMIN')")
    @Transactional
    public void delete(UUID id, UUID recordingId) {
        var call = calls.findLockedByIdAndTenant_IdAndDeletedAtIsNull(id,scope(null)).orElseThrow(this::missing);
        if (recordingId == null) call.markDeleted();
        else recording(call,recordingId).markDeleted();
    }
}
