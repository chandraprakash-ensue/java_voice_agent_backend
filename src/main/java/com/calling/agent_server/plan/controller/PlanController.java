package com.calling.agent_server.plan.controller;

import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.config.OpenApiConfig;
import com.calling.agent_server.plan.dto.AdminPlanResponse;
import com.calling.agent_server.plan.dto.CreatePlanRequest;
import com.calling.agent_server.plan.dto.PlanResponse;
import com.calling.agent_server.plan.dto.UpdatePlanRequest;
import com.calling.agent_server.plan.enums.PlanStatus;
import com.calling.agent_server.plan.service.PlanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.Valid;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Credit plans")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class PlanController {
    private final PlanService plans;

    public PlanController(PlanService plans) {
        this.plans = plans;
    }

    @GetMapping("/admin/plans")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "List all plans or filter by status", description = "Featured plans first, then ascending UUID.")
    public PageResponse<AdminPlanResponse> catalog(Authentication authentication,
            @RequestParam(required = false) PlanStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return plans.catalog(authentication, status, page, size);
    }

    @PostMapping("/admin/plans")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "Create a draft prepaid plan", description = """
            Price and wallet deposit are independent positive minor-unit amounts. Credits are a display quantity.
            Currency must match platform settings. Omitted rate and call limit copy the current platform defaults.
            """)
    @ApiResponse(responseCode = "201", description = "Draft created", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "Platform currency mismatch")
    public AdminPlanResponse create(Authentication authentication, @Valid @RequestBody CreatePlanRequest request) {
        return plans.create(authentication, request);
    }

    @GetMapping("/admin/plans/{planId}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "Read any plan including administrative audit fields")
    public AdminPlanResponse get(Authentication authentication, @PathVariable UUID planId) {
        return plans.get(authentication, planId);
    }

    @PatchMapping("/admin/plans/{planId}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "Edit, publish or archive a plan", description = """
            Include the last observed version and only the fields to change. Currency is immutable.
            Publishing does not update wallets, tenant overrides or existing call reservations.
            """)
    @ApiResponse(responseCode = "200", description = "Current plan and version", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "Stale version (PLAN_CHANGED) or platform currency mismatch")
    public AdminPlanResponse update(Authentication authentication, @PathVariable UUID planId,
                                    @Valid @RequestBody UpdatePlanRequest request) {
        return plans.update(authentication, planId, request);
    }

    @GetMapping("/plans")
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    @Operation(summary = "List published plans in the active tenant's wallet currency")
    public PageResponse<PlanResponse> published(Authentication authentication,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return plans.published(authentication, page, size);
    }

    @GetMapping("/plans/{planId}")
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    @Operation(summary = "Read one eligible published plan")
    @ApiResponse(responseCode = "200", description = "Published plan", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Plan unavailable for this tenant")
    public PlanResponse publishedPlan(Authentication authentication, @PathVariable UUID planId) {
        return plans.publishedPlan(authentication, planId);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ProblemDetail stalePlan() {
        ProblemDetail error = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "This plan has changed. Reload the latest version and review it before saving.");
        error.setProperty("code", "PLAN_CHANGED");
        return error;
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail planError(ResponseStatusException exception) {
        ProblemDetail error = exception.getBody();
        error.setProperty("code", switch (exception.getStatusCode().value()) {
            case 404 -> "PLAN_UNAVAILABLE";
            case 409 -> "CURRENCY_MISMATCH";
            default -> "INVALID_PLAN";
        });
        return error;
    }
}
