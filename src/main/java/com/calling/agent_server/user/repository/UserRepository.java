package com.calling.agent_server.user.repository;

import com.calling.agent_server.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);
    List<User> findAllUserByTenant_Id(UUID tenantId);

    Optional<User> findByIdAndTenant(UUID id, UUID tenant_id);
}
