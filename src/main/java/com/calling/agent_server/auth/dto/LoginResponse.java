package com.calling.agent_server.auth.dto;

import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.enums.ReviewStatus;

import java.util.UUID;

public record LoginResponse(

        String accessToken,
        String tokenType,
        long expiresIn,

        UUID userId,
        UUID tenantId,
        Role role,

        TenantStatus tenantStatus,
        ReviewStatus reviewStatus,

        boolean emailVerified,
        boolean phoneVerified

) {
    @Override
    public String toString() {
        return "LoginResponse[accessToken=REDACTED]";
    }
}