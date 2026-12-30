package com.calling.agent_server.plan.entity;

import com.calling.agent_server.plan.enums.PlanStatus;
import com.calling.agent_server.user.entity.User;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "credit_plans")
public class CreditPlan {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 60)
    private String name;

    @Column(nullable = false, length = 240)
    private String description;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(nullable = false)
    private long priceMinor;

    @Column(nullable = false)
    private int agentLimit;

    @Column(nullable = false)
    private long walletCreditMinor;

    @Column(nullable = false)
    private long ratePerMinuteMinor;

    @Column(nullable = false)
    private int maxCallSeconds;

    @Column(nullable = false)
    private boolean featured;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PlanStatus status = PlanStatus.DRAFT;

    @Version
    private long version;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private User createdBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private User updatedBy;

    @Column(nullable = false, updatable = false)
    private boolean starter;

    public boolean isStarter() { return starter; }

    protected CreditPlan() {
    }

    public CreditPlan(String currency, User actor) {
        this.currency = currency;
        this.createdBy = actor;
    }

    public void update(String name, String description, long priceMinor, int agentLimit,
                       long ratePerMinuteMinor, int maxCallSeconds, boolean featured, PlanStatus status, User actor) {
        this.name = name;
        this.description = description;
        this.priceMinor = priceMinor;
        this.agentLimit = agentLimit;
        this.walletCreditMinor = starter ? 1000 : priceMinor;
        this.ratePerMinuteMinor = ratePerMinuteMinor;
        this.maxCallSeconds = maxCallSeconds;
        this.featured = featured;
        this.status = status;
        this.updatedBy = actor;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getCurrency() { return currency; }
    public long getPriceMinor() { return priceMinor; }
    public int getAgentLimit() { return agentLimit; }
    public long getWalletCreditMinor() { return walletCreditMinor; }
    public long getRatePerMinuteMinor() { return ratePerMinuteMinor; }
    public int getMaxCallSeconds() { return maxCallSeconds; }
    public boolean isFeatured() { return featured; }
    public PlanStatus getStatus() { return status; }
    public long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getCreatedById() { return createdBy == null ? null : createdBy.getId(); }
    public UUID getUpdatedById() { return updatedBy == null ? null : updatedBy.getId(); }
}
