package com.calling.agent_server.admin.dto;

import com.calling.agent_server.tenant.enums.ReviewStatus;

import java.time.Instant;
import java.util.UUID;

public record TenantReviewStatusResponse(
        UUID tenantId,
        ReviewStatus reviewStatus,
        Instant updatedAt
) {
}
