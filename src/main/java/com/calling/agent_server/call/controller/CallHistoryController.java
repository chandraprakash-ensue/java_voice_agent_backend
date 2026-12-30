package com.calling.agent_server.call.controller;

import com.calling.agent_server.call.dto.InitiateCallRequest;
import com.calling.agent_server.call.dto.InternalCallIdentityResponse;
import com.calling.agent_server.call.service.CallHistoryService;
import com.calling.agent_server.call.service.OutboundCallService;
import com.calling.agent_server.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/calls")
@PreAuthorize("hasRole('TENANT_ADMIN')")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class CallHistoryController extends HistoryReads {
    private final OutboundCallService outbound;

    public CallHistoryController(CallHistoryService service, OutboundCallService outbound) {
        super(service);
        this.outbound = outbound;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Queue one outbound call for a published agent",
            description = """
                    Reserves the maximum cost before dispatch. The final charge uses the saved rate and
                    billable seconds, rounded up once to a whole minor unit and capped at the hold.
                    Reuse the Idempotency-Key with the same request to retrieve the reserved call.
                    """)
    @ApiResponse(responseCode = "202", description = "Call reserved or existing reservation returned")
    @ApiResponse(responseCode = "402", description = "Insufficient available balance for the maximum call cost")
    @ApiResponse(responseCode = "409", description = "Agent is unpublished or the key conflicts with an existing call")
    @ApiResponse(responseCode = "503", description = "Outbound routing unavailable or wallet billing paused")
    public InternalCallIdentityResponse initiate(
            @Parameter(description = "Client-generated key unique to this call within the tenant")
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody InitiateCallRequest request) {
        return outbound.initiate(key, request);
    }

    @DeleteMapping("/{callId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Soft delete a tenant call")
    public void deleteCall(@PathVariable UUID callId) {
        service.delete(callId, null);
    }

    @DeleteMapping("/{callId}/recordings/{recordingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Soft delete a recording")
    public void deleteRecording(@PathVariable UUID callId, @PathVariable UUID recordingId) {
        service.delete(callId, recordingId);
    }
}
