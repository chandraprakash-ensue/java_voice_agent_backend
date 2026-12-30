package com.calling.agent_server.plan.repository;

import com.calling.agent_server.plan.entity.CreditPlanRevision;
import org.springframework.data.repository.Repository;

import java.util.UUID;

public interface CreditPlanRevisionRepository extends Repository<CreditPlanRevision, UUID> {
    CreditPlanRevision save(CreditPlanRevision revision);
}
