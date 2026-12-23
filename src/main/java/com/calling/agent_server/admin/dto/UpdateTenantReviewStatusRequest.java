package com.calling.agent_server.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record UpdateTenantReviewStatusRequest(
        @NotBlank(message = "Review status is required")
        @Pattern(regexp = "APPROVED|REJECTED", message = "Review status must be APPROVED or REJECTED")
        @Schema(allowableValues = {"APPROVED", "REJECTED"}, example = "APPROVED")
        String reviewStatus
) {
}
