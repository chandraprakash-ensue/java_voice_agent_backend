package com.calling.agent_server.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record UpdateAgentStatusRequest(
        @NotBlank(message = "Status is required")
        @Pattern(regexp = "DRAFT|PUBLISHED|ARCHIVED", message = "Status must be DRAFT, PUBLISHED or ARCHIVED")
        @Schema(allowableValues = {"DRAFT", "PUBLISHED", "ARCHIVED"}, example = "PUBLISHED")
        String status
) {
}
