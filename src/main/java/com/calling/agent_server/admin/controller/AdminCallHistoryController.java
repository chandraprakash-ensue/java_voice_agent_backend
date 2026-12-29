package com.calling.agent_server.admin.controller;

import com.calling.agent_server.call.controller.HistoryReads;
import com.calling.agent_server.call.service.CallHistoryService;
import com.calling.agent_server.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/tenants/{tenantId}/calls")
@PreAuthorize("hasRole('SUPER_ADMIN')")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class AdminCallHistoryController extends HistoryReads {
    public AdminCallHistoryController(CallHistoryService service) {
        super(service);
    }
}
