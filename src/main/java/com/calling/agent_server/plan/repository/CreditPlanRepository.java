package com.calling.agent_server.plan.repository;

import com.calling.agent_server.plan.entity.CreditPlan;
import com.calling.agent_server.plan.enums.PlanStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface CreditPlanRepository extends JpaRepository<CreditPlan, UUID> {
    Optional<CreditPlan> findByStarterTrue();

    Page<CreditPlan> findAllByStatus(PlanStatus status, Pageable pageable);

    Page<CreditPlan> findAllByStatusAndCurrency(PlanStatus status, String currency, Pageable pageable);

    Optional<CreditPlan> findByIdAndStatusAndCurrency(UUID id, PlanStatus status, String currency);
}
