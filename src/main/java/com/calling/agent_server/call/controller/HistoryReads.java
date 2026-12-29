package com.calling.agent_server.call.controller;

import com.calling.agent_server.call.dto.*;
import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.call.dto.CallHistory.*;
import com.calling.agent_server.call.service.CallHistoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.*;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@ApiResponse(responseCode = "400", description = "Invalid filters, page or identifier")
@ApiResponse(responseCode = "401", description = "JWT required")
@ApiResponse(responseCode = "403", description = "Insufficient access")
@ApiResponse(responseCode = "404", description = "Resource unavailable")
public abstract class HistoryReads {
    protected final CallHistoryService service;

    protected HistoryReads(CallHistoryService service) {
        this.service = service;
    }

    @GetMapping("")
    @Operation(summary = "List calls by agent, status, direction, inclusive UTC dates or search")
    public PageResponse<Entry> list(@PathVariable(required = false) UUID tenantId, @org.springdoc.core.annotations.ParameterObject @ModelAttribute Filters filters,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.list(tenantId, filters, page, size);
    }

    @GetMapping("/summary")
    @Operation(summary = "Summarize filtered calls. Connected includes answered or connected/completed calls. Failed includes all nonsuccess terminal states. Duration excludes missing durations. Latency averages measured per-call averages.")
    public Summary summary(@PathVariable(required = false) UUID tenantId, @org.springdoc.core.annotations.ParameterObject @ModelAttribute Filters filters) {
        return service.summary(tenantId, filters);
    }

    @GetMapping("/{callId}")
    @Operation(summary = "Call details and first 100 recording summaries")
    public Details detail(@PathVariable(required = false) UUID tenantId, @PathVariable UUID callId) {
        return service.detail(tenantId, callId);
    }

    @GetMapping("/{callId}/turns")
    @Operation(summary = "Ordered conversation turns")
    public PageResponse<TurnResponse> turns(@PathVariable(required = false) UUID tenantId, @PathVariable UUID callId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.turns(tenantId, callId, page, size);
    }

    @GetMapping("/{callId}/transcript-lines")
    @Operation(summary = "Read up to 100 messages after a sequence")
    public List<TranscriptLineResponse> lines(@PathVariable(required = false) UUID tenantId, @PathVariable UUID callId,
            @RequestParam(defaultValue = "0") int afterSeq, @RequestParam(defaultValue = "100") int limit) {
        return service.lines(tenantId, callId, afterSeq, limit);
    }

    @GetMapping("/recordings")
    @Operation(summary = "Tenant recordings")
    public PageResponse<RecordingResponse> allRecordings(@PathVariable(required = false) UUID tenantId, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.recordings(tenantId, null, page, size);
    }

    @GetMapping("/{callId}/recordings")
    @Operation(summary = "Call recordings")
    public PageResponse<RecordingResponse> recordings(@PathVariable(required = false) UUID tenantId, @PathVariable UUID callId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return service.recordings(tenantId, callId, page, size);
    }

    @GetMapping("/{callId}/recordings/{recordingId}/playback")
    @Operation(summary = "Authorize short-lived private playback")
    public Playback playback(@PathVariable(required = false) UUID tenantId, @PathVariable UUID callId, @PathVariable UUID recordingId) {
        return service.playback(tenantId, callId, recordingId);
    }

    @GetMapping(value = "/{callId}/transcript/download", produces = "text/plain")
    @Operation(summary = "Download the ordered transcript as UTF-8 text")
    public void download(@PathVariable(required = false) UUID tenantId, @PathVariable UUID callId, HttpServletResponse response) throws IOException {
        var batch = service.lines(tenantId, callId, 0, 100);
        var archive = batch.isEmpty() ? service.archivedTranscript(tenantId, callId) : java.util.List.<String>of();
        response.setContentType("text/plain;charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=\"transcript-" + callId + ".txt\"");
        var writer = response.getWriter();
        archive.forEach(writer::println);
        while (!batch.isEmpty()) {
            for (var line : batch) writer.println(line.role() + ": " + line.content());
            if (batch.size() < 100 || writer.checkError()) break;
            batch = service.lines(tenantId, callId, batch.get(batch.size()-1).seq(), 100);
        }
    }
}
