package com.calling.agent_server.admin.dto;

import com.calling.agent_server.user.enums.Role;

import java.time.Instant;
import java.util.UUID;

public record TenantAdminResponse(
        UUID userId,
        String fullName,
        String email,
        String phoneNumber,
        Role role,
        boolean enabled,
        boolean emailVerified,
        boolean phoneVerified,
        Instant createdAt
) {
}
