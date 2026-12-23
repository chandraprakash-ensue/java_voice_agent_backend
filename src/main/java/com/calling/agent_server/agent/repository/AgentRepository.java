package com.calling.agent_server.agent.repository;

import com.calling.agent_server.agent.entity.Agent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AgentRepository extends JpaRepository<Agent, UUID> {
    Page<Agent> findAllByTenant_Id(
            UUID tenantId,
            Pageable pageable
    );
}
