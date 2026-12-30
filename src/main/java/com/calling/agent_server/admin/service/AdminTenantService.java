package com.calling.agent_server.admin.service;

import com.calling.agent_server.admin.dto.SuperAdminTenantResponse;
import com.calling.agent_server.admin.dto.TenantAdminResponse;
import com.calling.agent_server.admin.dto.TenantBusinessResponse;
import com.calling.agent_server.admin.dto.TenantMemberResponse;
import com.calling.agent_server.admin.dto.TenantReviewStatusResponse;
import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.enums.ReviewStatus;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.tenant.repository.TenantSpecifications;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.projection.TenantUserSummary;
import com.calling.agent_server.user.repository.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AdminTenantService {

    private static final Sort NEWEST_FIRST = Sort.by(
            Sort.Order.desc("createdAt"),
            Sort.Order.desc("id")
    );

    private final com.calling.agent_server.wallet.service.WalletService wallet;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;

    public AdminTenantService(
            com.calling.agent_server.wallet.service.WalletService wallet,
            TenantRepository tenantRepository,
            UserRepository userRepository
    ) {
        this.wallet = wallet;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public TenantReviewStatusResponse updateReviewStatus(
            UUID tenantId,
            ReviewStatus reviewStatus,
            Authentication authentication
    ) {
        if (authentication == null) {
            throw new AccessDeniedException("Access denied");
        }
        UUID userId;
        try {
            userId = UUID.fromString(authentication.getName());
        } catch (IllegalArgumentException exception) {
            throw new AccessDeniedException("Access denied");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AccessDeniedException("User not found"));
        if (!user.isEnabled() || user.getRole() != Role.SUPER_ADMIN) {
            throw new AccessDeniedException("Access denied");
        }

        if (reviewStatus != ReviewStatus.APPROVED && reviewStatus != ReviewStatus.REJECTED) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Review status must be APPROVED or REJECTED");
        }

        Tenant tenant = tenantRepository.findByIdForUpdate(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found"));

        if (tenant.getStatus() == TenantStatus.PENDING_VERIFICATION
                || tenant.getReviewStatus() == ReviewStatus.NOT_SUBMITTED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email and phone verification are required");
        }
        if (tenant.getStatus() == TenantStatus.ACTIVE && tenant.getTrialStatus() == ReviewStatus.PENDING
                && reviewStatus == ReviewStatus.APPROVED) {
            wallet.reviewTrial(authentication, tenantId, reviewStatus);
        }
        if (tenant.getReviewStatus() != reviewStatus) {
            tenant.setReviewStatus(reviewStatus);
            tenantRepository.flush();
        }

        return new TenantReviewStatusResponse(tenant.getId(), tenant.getReviewStatus(), tenant.getUpdatedAt());
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public PageResponse<SuperAdminTenantResponse> getTenants(
            int page,
            int size,
            String search,
            TenantStatus status,
            ReviewStatus reviewStatus
    ) {
        String normalizedSearch =
                search == null || search.isBlank() ? null : search.trim();

        Page<Tenant> tenants = tenantRepository.findAll(
                TenantSpecifications.matching(normalizedSearch, status, reviewStatus),
                PageRequest.of(page, size, NEWEST_FIRST)
        );

        Map<UUID, List<TenantUserSummary>> usersByTenant =
                findUsersByTenant(tenants.getContent());

        return PageResponse.from(tenants.map(tenant -> toResponse(
                tenant,
                usersByTenant.getOrDefault(tenant.getId(), List.of())
        )));
    }

    private Map<UUID, List<TenantUserSummary>> findUsersByTenant(List<Tenant> tenants) {
        if (tenants.isEmpty()) {
            return Map.of();
        }

        List<UUID> tenantIds = tenants.stream()
                .map(Tenant::getId)
                .toList();

        return userRepository.findSummariesByTenantIds(tenantIds)
                .stream()
                .collect(Collectors.groupingBy(TenantUserSummary::tenantId));
    }

    private SuperAdminTenantResponse toResponse(
            Tenant tenant,
            List<TenantUserSummary> users
    ) {
        List<TenantAdminResponse> admins = users.stream()
                .filter(user -> user.role() == Role.TENANT_ADMIN)
                .map(AdminTenantService::toAdminResponse)
                .toList();

        List<TenantMemberResponse> members = users.stream()
                .map(AdminTenantService::toMemberResponse)
                .toList();

        return new SuperAdminTenantResponse(
                tenant.getId(),
                tenant.getBusinessName(),
                tenant.getStatus(),
                tenant.getReviewStatus(),
                tenant.getCreatedAt(),
                tenant.getUpdatedAt(),
                new TenantBusinessResponse(
                        tenant.getBusinessName(),
                        tenant.getBusinessUseCase()
                ),
                admins,
                members,
                members.size()
        );
    }

    private static TenantAdminResponse toAdminResponse(TenantUserSummary user) {
        return new TenantAdminResponse(
                user.id(),
                user.fullName(),
                user.email(),
                user.phoneNumber(),
                user.role(),
                user.enabled(),
                user.emailVerifiedAt() != null,
                user.phoneVerifiedAt() != null,
                user.createdAt()
        );
    }

    private static TenantMemberResponse toMemberResponse(TenantUserSummary user) {
        return new TenantMemberResponse(
                user.id(),
                user.fullName(),
                user.email(),
                user.role(),
                user.enabled(),
                user.createdAt()
        );
    }
}
