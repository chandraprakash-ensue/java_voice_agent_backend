package com.calling.agent_server.auth.dto;

import com.calling.agent_server.tenant.enums.ReviewStatus;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.user.enums.Role;

import java.util.UUID;

public record RegisterResponse(
        UUID userId,
        UUID tenantId,
        String fullName,
        String email,
        Role role,
        TenantStatus tenantStatus,
        ReviewStatus reviewStatus
) {
    @Override
    public String toString() {
        return "RegisterResponse[redacted]";
    }
}
