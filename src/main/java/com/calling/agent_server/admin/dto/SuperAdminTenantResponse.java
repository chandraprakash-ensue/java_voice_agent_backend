package com.calling.agent_server.admin.dto;

import com.calling.agent_server.tenant.enums.ReviewStatus;
import com.calling.agent_server.tenant.enums.TenantStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * @param members     every user belonging to the tenant, tenant admins included
 * @param memberCount size of {@code members}, i.e. admins plus regular members
 */
public record SuperAdminTenantResponse(
        UUID tenantId,
        String name,
        TenantStatus status,
        ReviewStatus reviewStatus,
        Instant createdAt,
        Instant updatedAt,
        TenantBusinessResponse business,
        List<TenantAdminResponse> admins,
        List<TenantMemberResponse> members,
        int memberCount
) {
}
