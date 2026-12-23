package com.calling.agent_server.call.controller;

import com.calling.agent_server.call.dto.*;
import com.calling.agent_server.call.service.CallIngestionService;
import com.calling.agent_server.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/internal/calls")
@Tag(name = "Internal calls")
@SecurityRequirement(name = OpenApiConfig.WORKER_AUTH)
public class CallIngestionController {
    private final CallIngestionService service;

    public CallIngestionController(CallIngestionService service) {
        this.service = service;
    }

    @PutMapping("/{callId}/transcript-lines/{seq}")
    @Operation(summary = "Persist a transcript line", description = "One-based sequence. Identical retries return the original message, including after completion.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Created", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "200", description = "Persisted", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "Invalid path or payload", content = @Content),
            @ApiResponse(responseCode = "401", description = "Worker credential required", content = @Content),
            @ApiResponse(responseCode = "403", description = "Worker permission required", content = @Content),
            @ApiResponse(responseCode = "404", description = "Call or record unavailable", content = @Content),
            @ApiResponse(responseCode = "409", description = "Conflicting data for this identity", content = @Content)
    })
    public ResponseEntity<TranscriptLineResponse> putTranscriptLine(
            @PathVariable UUID callId, @PathVariable @Positive int seq,
            @Valid @RequestBody TranscriptLineRequest request) {
        var result = service.putTranscriptLine(callId, seq, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.value());
    }

    @PutMapping("/{callId}/recordings/{recordingSid}")
    @Operation(summary = "Persist private recording metadata", description = "AVAILABLE requires a configured bucket and the exact recording key for this call and recording SID.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Created", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "200", description = "Persisted", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "Invalid path or payload", content = @Content),
            @ApiResponse(responseCode = "401", description = "Worker credential required", content = @Content),
            @ApiResponse(responseCode = "403", description = "Worker permission required", content = @Content),
            @ApiResponse(responseCode = "404", description = "Call or record unavailable", content = @Content),
            @ApiResponse(responseCode = "409", description = "Conflicting data for this identity", content = @Content)
    })
    public ResponseEntity<RecordingResponse> putRecording(
            @PathVariable UUID callId, @PathVariable @jakarta.validation.constraints.Pattern(regexp = "RE[0-9a-fA-F]{32}") String recordingSid,
            @Valid @RequestBody RecordingRequest request) {
        var result = service.putRecording(callId, recordingSid, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.value());
    }

    @PutMapping("/{callId}/turns/{turnIndex}")
    @Operation(summary = "Persist a conversation turn", description = "One-based index. Retries can fill missing text and metrics or mark an interruption.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Created", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "200", description = "Persisted", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "Invalid path or payload", content = @Content),
            @ApiResponse(responseCode = "401", description = "Worker credential required", content = @Content),
            @ApiResponse(responseCode = "403", description = "Worker permission required", content = @Content),
            @ApiResponse(responseCode = "404", description = "Call or record unavailable", content = @Content),
            @ApiResponse(responseCode = "409", description = "Conflicting data for this identity", content = @Content)
    })
    public ResponseEntity<TurnResponse> putTurn(
            @PathVariable UUID callId, @PathVariable @Positive int turnIndex,
            @Valid @RequestBody TurnRequest request) {
        var result = service.putTurn(callId, turnIndex, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.value());
    }
}
