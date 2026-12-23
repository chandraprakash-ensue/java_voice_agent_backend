package com.calling.agent_server.admin.dto;

import com.calling.agent_server.user.enums.Role;

import java.time.Instant;
import java.util.UUID;

public record TenantMemberResponse(
        UUID userId,
        String fullName,
        String email,
        Role role,
        boolean enabled,
        Instant createdAt
) {
}
