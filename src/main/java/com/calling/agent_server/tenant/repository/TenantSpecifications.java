package com.calling.agent_server.tenant.repository;

import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.enums.ReviewStatus;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.enums.Role;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class TenantSpecifications {

    private static final char LIKE_ESCAPE = '\\';

    private TenantSpecifications() {
    }

    /**
     * Matches tenants by optional status filters and an optional
     * case-insensitive search on the business name or a tenant admin's email.
     * Null arguments are ignored.
     */
    public static Specification<Tenant> matching(
            String search,
            TenantStatus status,
            ReviewStatus reviewStatus
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }

            if (reviewStatus != null) {
                predicates.add(cb.equal(root.get("reviewStatus"), reviewStatus));
            }

            if (search != null) {
                String pattern = "%" + escapeLike(search.toLowerCase(Locale.ROOT)) + "%";

                Subquery<UUID> adminEmailMatch = query.subquery(UUID.class);
                Root<User> user = adminEmailMatch.from(User.class);
                adminEmailMatch
                        .select(user.get("id"))
                        .where(
                                cb.equal(user.get("tenant"), root),
                                cb.equal(user.get("role"), Role.TENANT_ADMIN),
                                cb.like(cb.lower(user.get("email")), pattern, LIKE_ESCAPE)
                        );

                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("businessName")), pattern, LIKE_ESCAPE),
                        cb.exists(adminEmailMatch)
                ));
            }

            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
