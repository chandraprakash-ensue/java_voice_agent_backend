package com.calling.agent_server.admin.controller;

import com.calling.agent_server.admin.dto.SuperAdminTenantResponse;
import com.calling.agent_server.admin.dto.TenantReviewStatusResponse;
import com.calling.agent_server.admin.dto.UpdateTenantReviewStatusRequest;
import com.calling.agent_server.admin.service.AdminTenantService;
import com.calling.agent_server.agent.dto.AgentResponse;
import com.calling.agent_server.agent.service.AgentService;
import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.config.OpenApiConfig;
import com.calling.agent_server.tenant.enums.ReviewStatus;
import com.calling.agent_server.tenant.enums.TenantStatus;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Super admin access is enforced by the security
 * filter chain and service method security.
 */
@RestController
@RequestMapping("/api/v1/admin/tenants")
@Tag(name = "Super Admin")
public class AdminTenantController {

    static final int MAX_PAGE_SIZE = 100;

    private final AdminTenantService adminTenantService;
    private final AgentService agentService;

    public AdminTenantController(
            AdminTenantService adminTenantService,
            AgentService agentService
    ) {
        this.adminTenantService = adminTenantService;
        this.agentService = agentService;
    }

    @PatchMapping("/{tenantId}/review-status")
    @Operation(summary = "Update tenant review status",
            description = "Requires an enabled SUPER_ADMIN. Accepts APPROVED or REJECTED. Repeating the current decision leaves the timestamp unchanged.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Review decision saved", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "Invalid tenant ID or review status",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required", content = @Content),
            @ApiResponse(responseCode = "403", description = "Enabled Super Admin account required", content = @Content),
            @ApiResponse(responseCode = "404", description = "Tenant not found", content = @Content)
    })
    public ResponseEntity<TenantReviewStatusResponse> updateReviewStatus(
            @Parameter(description = "Unique identifier of the tenant") @PathVariable UUID tenantId,
            @Valid @RequestBody UpdateTenantReviewStatusRequest request,
            @Parameter(hidden = true) Authentication authentication
    ) {
        return ResponseEntity.ok(adminTenantService.updateReviewStatus(
                tenantId, ReviewStatus.valueOf(request.reviewStatus()), authentication));
    }

    // Fetch all tenants

    @GetMapping
    @Operation(
            summary = "List tenants",
            description = """
                    Requires the SUPER_ADMIN role.
                    Returns a page of tenants with their
                    administrators and members.
                    """,
            security = @SecurityRequirement(
                    name = OpenApiConfig.BEARER_AUTH
            )
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "Tenant page",
                    useReturnTypeSchema = true
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid query parameters",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(
                                    implementation = ProblemDetail.class
                            )
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Authentication required",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Super Admin role required",
                    content = @Content
            )
    })
    public ResponseEntity<PageResponse<SuperAdminTenantResponse>> getTenants(

            @Parameter(description = "Zero-based page number")
            @RequestParam(defaultValue = "0")
            @Min(value = 0, message = "Page must be greater than or equal to 0")
            int page,

            @Parameter(description = "Number of tenants per page")
            @RequestParam(defaultValue = "20")
            @Min(value = 1, message = "Size must be between 1 and " + MAX_PAGE_SIZE)
            @Max(value = MAX_PAGE_SIZE, message = "Size must be between 1 and " + MAX_PAGE_SIZE)
            int size,

            @Parameter(description = "Search by business name or tenant administrator email")
            @RequestParam(required = false)
            @Size(max = 254, message = "Search must not exceed 254 characters")
            String search,

            @Parameter(description = "Filter by tenant status")
            @RequestParam(required = false)
            TenantStatus status,

            @Parameter(description = "Filter by review status")
            @RequestParam(required = false)
            ReviewStatus reviewStatus
    ) {

        return ResponseEntity.ok(
                adminTenantService.getTenants(
                        page,
                        size,
                        search,
                        status,
                        reviewStatus
                )
        );
    }

    // Fetch all agents belonging to a specific tenant

    @GetMapping("/{tenantId}/agents")
    @Operation(
            summary = "List agents of a specific tenant",
            description = """
                    Requires the SUPER_ADMIN role.
                    Returns a paginated list of agents belonging
                    to the specified tenant, including their
                    prompts, settings and status.
                    """,
            security = @SecurityRequirement(
                    name = OpenApiConfig.BEARER_AUTH
            )
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "Tenant agents retrieved successfully",
                    useReturnTypeSchema = true
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid query parameters or tenant ID",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(
                                    implementation = ProblemDetail.class
                            )
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Authentication required",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Super Admin role required",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Tenant not found"
            )
    })
    public ResponseEntity<PageResponse<AgentResponse>> getTenantAgents(

            @Parameter(description = "Unique identifier of the tenant")
            @PathVariable UUID tenantId,

            @Parameter(description = "Zero-based page number")
            @RequestParam(defaultValue = "0")
            @Min(value = 0, message = "Page must be greater than or equal to 0")
            int page,

            @Parameter(description = "Number of agents per page")
            @RequestParam(defaultValue = "20")
            @Min(value = 1, message = "Size must be between 1 and " + MAX_PAGE_SIZE)
            @Max(value = MAX_PAGE_SIZE, message = "Size must be between 1 and " + MAX_PAGE_SIZE)
            int size,

            @Parameter(hidden = true)
            Authentication authentication
    ) {

        return ResponseEntity.ok(
                agentService.getTenantAgents(
                        tenantId,
                        authentication,
                        page,
                        size
                )
        );
    }
}
