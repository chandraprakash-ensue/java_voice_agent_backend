package com.calling.agent_server.call.service;

import com.calling.agent_server.call.dto.*;
import com.calling.agent_server.call.entity.*;
import com.calling.agent_server.call.repository.CallTurnRepository;
import com.calling.agent_server.call.repository.CallRecordingRepository;
import com.calling.agent_server.call.enums.CallRecordingStatus;
import org.springframework.dao.DataIntegrityViolationException;
import com.calling.agent_server.call.repository.CallTranscriptLineRepository;
import java.util.Objects;
import com.calling.agent_server.config.InternalWorkerRegistry;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.UUID;

@Service
@Transactional
@PreAuthorize("hasAuthority('" + InternalWorkerRegistry.CALL_AUTHORITY + "')")
public class CallIngestionService {
    private final WorkerCallAccess access;
    private final CallTurnRepository turns;

    private final CallTranscriptLineRepository lines;

    private final CallRecordingRepository recordings;
    private final CallStorage storage;

    public CallIngestionService(WorkerCallAccess access, CallTurnRepository turns, CallTranscriptLineRepository lines,
                                CallRecordingRepository recordings, CallStorage storage) {
        this.recordings = recordings;
        this.storage = storage;
        this.lines = lines;
        this.access = access;
        this.turns = turns;
    }

    public record Saved<T>(boolean created, T value) {}

    public Saved<RecordingResponse> putRecording(UUID callId, String sid, RecordingRequest request) {
        CallLog call = access.lock(callId);
        var previous = recordings.findByRecordingSid(sid);
        var recording = previous.orElseGet(() -> new CallRecording(call));
        if (!recording.getCallLog().getId().equals(callId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Recording SID already assigned");
        }
        if (recording.getDeletedAt() != null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recording unavailable");
        }
        if (request.storageBucket() != null || request.storageKey() != null
                || request.status() == CallRecordingStatus.AVAILABLE) {
            storage.validateRecording(call, sid, request.storageBucket(), request.storageKey());
        }
        if (recording.getStatus() == CallRecordingStatus.AVAILABLE
                || (recording.getStatus() == CallRecordingStatus.FAILED && request.status() == CallRecordingStatus.PENDING)) {
            return new Saved<>(false, RecordingResponse.from(recording));
        }
        recording.setRecordingSid(sid);
        recording.setStatus(request.status());
        if (request.storageBucket() != null) {
            recording.setStorageBucket(request.storageBucket());
            recording.setStorageKey(request.storageKey());
        }
        if (request.contentType() != null) recording.setContentType(request.contentType());
        if (request.sizeBytes() != null) recording.setSizeBytes(request.sizeBytes());
        if (request.durationSeconds() != null) recording.setDurationSeconds(request.durationSeconds());
        try {
            return new Saved<>(previous.isEmpty(), RecordingResponse.from(recordings.saveAndFlush(recording)));
        } catch (DataIntegrityViolationException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Recording identity already assigned", conflict);
        }
    }

    public Saved<TranscriptLineResponse> putTranscriptLine(UUID callId, int seq, TranscriptLineRequest request) {
        CallLog call = access.lock(callId);
        var previous = lines.findByCallLog_IdAndSeq(callId, seq);
        if (previous.isPresent()) {
            var line = previous.get();
            if (line.getRole() != request.role() || !line.getContent().equals(request.content())
                    || !Objects.equals(line.getOffsetMs(), request.offsetMs())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Transcript sequence already assigned");
            }
            return new Saved<>(false, TranscriptLineResponse.from(line));
        }
        var line = new CallTranscriptLine(call, seq, request.role(), request.content());
        line.setOffsetMs(request.offsetMs());
        return new Saved<>(true, TranscriptLineResponse.from(lines.saveAndFlush(line)));
    }

    public Saved<TurnResponse> putTurn(UUID callId, int index, TurnRequest request) {
        CallLog call = access.lock(callId);
        var previous = turns.findByCallLog_IdAndTurnIndex(callId, index);
        CallTurn turn = previous.orElseGet(() -> new CallTurn(call, index));
        turn.setUserText(fill(turn.getUserText(), request.userText()));
        turn.setAgentText(fill(turn.getAgentText(), request.agentText()));
        turn.setIntent(fill(turn.getIntent(), request.intent()));
        turn.setNodeBefore(fill(turn.getNodeBefore(), request.nodeBefore()));
        turn.setNodeAfter(fill(turn.getNodeAfter(), request.nodeAfter()));
        turn.setResponseSeconds(measurement(turn.getResponseSeconds(), request.responseSeconds()));
        turn.setRouteMs(measurement(turn.getRouteMs(), request.routeMs()));
        turn.setInterrupted(turn.isInterrupted() || Boolean.TRUE.equals(request.interrupted()));
        turns.saveAndFlush(turn);

        var totals = turns.metrics(callId);
        call.setTurnCount(totals.getTurnCount());
        call.setAvgResponseSeconds(totals.getAvgResponseSeconds());
        call.setAvgRouteMs(totals.getAvgRouteMs());
        return new Saved<>(previous.isEmpty(), TurnResponse.from(turn));
    }

    private String fill(String stored, String incoming) {
        if (incoming == null || incoming.isBlank()) return stored;
        if (stored != null && !stored.isBlank() && !stored.equals(incoming)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Turn content already finalized");
        }
        return incoming;
    }

    private BigDecimal measurement(BigDecimal stored, BigDecimal incoming) {
        if (stored == null || stored.signum() == 0) return incoming == null ? stored : incoming;
        if (incoming != null && incoming.signum() > 0 && stored.compareTo(incoming) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Turn measurement already finalized");
        }
        return stored;
    }
}
