package com.calling.agent_server.user.repository;

import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.projection.TenantUserSummary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {
    @Query("select u from User u where lower(u.email) = lower(:email)")
    Optional<User> findByEmailIgnoreCase(@Param("email") String email);

    @Query("select count(u) > 0 from User u where lower(u.email) = lower(:email)")
    boolean existsByEmailIgnoreCase(@Param("email") String email);
    @Query("select u from User u where u.tenant.id = :tenantId")
    List<User> findAllUserByTenant_Id(@Param("tenantId") UUID tenantId);

    @Query("select u from User u where u.id = :userId and u.tenant.id = :tenantId")
    Optional<User> findByIdAndTenant_Id(@Param("userId") UUID userId, @Param("tenantId") UUID tenantId);

    @Query("""
            select new com.calling.agent_server.user.projection.TenantUserSummary(
                u.id,
                u.tenant.id,
                u.fullName,
                u.email,
                u.phoneNumber,
                u.role,
                u.enabled,
                u.emailVerifiedAt,
                u.phoneVerifiedAt,
                u.createdAt
            )
            from User u
            where u.tenant.id in :tenantIds
            order by u.createdAt asc, u.id asc
            """)
    List<TenantUserSummary> findSummariesByTenantIds(
            @Param("tenantIds") Collection<UUID> tenantIds
    );
}
