package com.calling.agent_server.agent.repository;

import com.calling.agent_server.agent.entity.Agent;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;
import java.util.UUID;

public interface AgentRepository extends JpaRepository<Agent, UUID> {
    long countByTenant_IdAndDeletedAtIsNull(UUID tenantId);

    Page<Agent> findAllByTenant_IdAndDeletedAtIsNull(
            UUID tenantId,
            Pageable pageable
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Agent> findByIdAndTenant_IdAndDeletedAtIsNull(UUID agentId, UUID tenantId);
}
