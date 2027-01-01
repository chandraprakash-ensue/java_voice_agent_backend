package com.calling.agent_server.call.controller;

import com.calling.agent_server.call.dto.*;
import com.calling.agent_server.call.service.BatchService;
import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class BatchController {
    private final BatchService service;
    public BatchController(BatchService service) { this.service = service; }

    @GetMapping("/call-batches/enabled")
    public boolean enabled() { return service.enabled(); }

    @PostMapping("/call-batches")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BatchResponse create(Authentication auth, @RequestHeader("Idempotency-Key") String key,
                                @Valid @RequestBody BatchRequest request) {
        return service.create(auth, key, request);
    }

    @GetMapping({"/call-batches", "/admin/tenants/{tenantId}/call-batches"})
    public PageResponse<BatchResponse> list(Authentication auth, @PathVariable(required = false) UUID tenantId,
            @RequestParam(defaultValue = "0") @Min(0) int page, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(auth, tenantId, PageRequest.of(page, size));
    }

    @GetMapping({"/call-batches/{id}", "/admin/tenants/{tenantId}/call-batches/{id}"})
    public BatchResponse detail(Authentication auth, @PathVariable(required = false) UUID tenantId, @PathVariable UUID id) {
        return service.get(auth, tenantId, id);
    }

    @GetMapping({"/call-batches/{id}/items", "/admin/tenants/{tenantId}/call-batches/{id}/items"})
    public PageResponse<BatchResponse.Item> rows(Authentication auth, @PathVariable(required = false) UUID tenantId,
            @PathVariable UUID id, @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.rows(auth, tenantId, id, PageRequest.of(page, size));
    }

    @GetMapping("/call-batches/{id}/terms")
    public BatchService.Terms terms(Authentication auth, @PathVariable UUID id) {
        return service.preview(auth, id);
    }

    @PostMapping("/call-batches/{id}/{action:pause|resume|cancel}")
    public BatchResponse action(Authentication auth, @PathVariable UUID id, @PathVariable String action,
                                @Valid @RequestBody BatchRequest.Action body) {
        return service.action(auth, id, action, body);
    }
}
