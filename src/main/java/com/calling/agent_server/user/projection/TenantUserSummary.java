package com.calling.agent_server.user.projection;

import com.calling.agent_server.user.enums.Role;

import java.time.Instant;
import java.util.UUID;

/**
 * Read-only view of a tenant user that deliberately excludes credentials
 * such as the password hash.
 */
public record TenantUserSummary(
        UUID id,
        UUID tenantId,
        String fullName,
        String email,
        String phoneNumber,
        Role role,
        boolean enabled,
        Instant emailVerifiedAt,
        Instant phoneVerifiedAt,
        Instant createdAt
) {
}
