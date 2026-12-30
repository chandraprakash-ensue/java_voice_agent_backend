package com.calling.agent_server.plan.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

@Entity
@Immutable
@Table(name = "credit_plan_revisions")
public class CreditPlanRevision {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id", nullable = false)
    private CreditPlan plan;

    @Column(nullable = false)
    private long version;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private JsonNode snapshot;

    protected CreditPlanRevision() {
    }

    public CreditPlanRevision(CreditPlan plan, JsonNode snapshot) {
        this.plan = plan;
        this.version = plan.getVersion();
        this.snapshot = snapshot;
    }
}
