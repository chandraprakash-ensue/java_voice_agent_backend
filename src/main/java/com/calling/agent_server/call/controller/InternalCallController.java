package com.calling.agent_server.call.controller;

import com.calling.agent_server.call.dto.InternalCallIdentityResponse;
import com.calling.agent_server.call.dto.RegisterInboundCallRequest;
import com.calling.agent_server.call.dto.UpdateCallRequest;
import com.calling.agent_server.call.dto.UpdatedCallResponse;
import java.util.UUID;
import com.calling.agent_server.call.service.InternalCallService;
import com.calling.agent_server.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/internal/calls")
@Tag(name = "Internal calls", description = "Voice worker call registration and identity lookup")
public class InternalCallController {

    private final InternalCallService internalCallService;

    public InternalCallController(InternalCallService internalCallService) {
        this.internalCallService = internalCallService;
    }

    @PostMapping
    @Operation(summary = "Register an inbound call",
            description = "Resolves the tenant and agent from the authenticated worker's configured Twilio route. Replays an existing call when its CallSid has the same ownership.",
            security = @SecurityRequirement(name = OpenApiConfig.WORKER_AUTH))
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Inbound call registered", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "200", description = "Existing call identity returned", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "Invalid inbound call request",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))),
            @ApiResponse(responseCode = "401", description = "Internal worker credential required", content = @Content),
            @ApiResponse(responseCode = "403", description = "Inbound route or agent unavailable to this worker", content = @Content),
            @ApiResponse(responseCode = "404", description = "Previously registered call has been deleted", content = @Content),
            @ApiResponse(responseCode = "409", description = "CallSid registration conflicts with its existing route", content = @Content)
    })
    public ResponseEntity<InternalCallIdentityResponse> register(@Valid @RequestBody RegisterInboundCallRequest request) {
        InternalCallService.Registration registration = internalCallService.registerInboundCall(request);
        return ResponseEntity.status(registration.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(registration.identity());
    }

    @PatchMapping("/{callId}")
    @Operation(summary = "Update a registered call", security = @SecurityRequirement(name = OpenApiConfig.WORKER_AUTH),
            description = """
                    Supply only changed fields. Nulls, older sequences, backward transitions and conflicting
                    terminal statuses are ignored. For an answered outbound call with a missing duration,
                    replay the same terminal sequence with durationSeconds or send a duration-only update.
                    The first final duration settles the hold once.
                    """)
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Current call", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "Invalid SID, timestamps, status or duration", content = @Content),
            @ApiResponse(responseCode = "401", description = "Worker token required", content = @Content),
            @ApiResponse(responseCode = "403", description = "Worker permission required", content = @Content),
            @ApiResponse(responseCode = "404", description = "Call unavailable to worker", content = @Content),
            @ApiResponse(responseCode = "409", description = "CallSid reassignment or collision", content = @Content)
    })
    public UpdatedCallResponse update(@PathVariable UUID callId, @Valid @RequestBody UpdateCallRequest request) {
        return internalCallService.update(callId, request);
    }

    @GetMapping("/by-sid/{callSid}")
    @Operation(summary = "Get an authorized call identity by Twilio CallSid",
            description = "Returns existing call identity only for an assigned tenant and agent. Soft-deleted calls are excluded.",
            security = @SecurityRequirement(name = OpenApiConfig.WORKER_AUTH))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Authorized call identity", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "Invalid Twilio CallSid",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))),
            @ApiResponse(responseCode = "401", description = "Internal worker credential required", content = @Content),
            @ApiResponse(responseCode = "403", description = "Worker lacks the internal call permission", content = @Content),
            @ApiResponse(responseCode = "404", description = "Call unknown, unauthorized or soft deleted", content = @Content)
    })
    public ResponseEntity<InternalCallIdentityResponse> getBySid(
            @Parameter(description = "Twilio CallSid") @PathVariable
            @Pattern(regexp = "CA[0-9a-fA-F]{32}", message = "Invalid Twilio CallSid") String callSid) {
        return ResponseEntity.ok(internalCallService.getBySid(callSid));
    }
}
