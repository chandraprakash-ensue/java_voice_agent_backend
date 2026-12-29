package com.calling.agent_server.wallet.entity;

import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.user.entity.User;
import jakarta.persistence.*;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "wallet_tenant_pricing")
public class TenantPricing {
    @Id
    @Column(name = "tenant_id")
    private UUID tenantId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", updatable = false)
    private Tenant tenant;

    @Column(name = "rate_per_minute_minor", nullable = false)
    private long ratePerMinuteMinor;

    @Column(name = "max_call_seconds", nullable = false)
    private int maxCallSeconds;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "updated_by", nullable = false)
    private User updatedBy;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TenantPricing() {
    }

    public TenantPricing(Tenant tenant) {
        this.tenant = tenant;
    }

    public void update(long rate, int seconds, User actor) {
        this.ratePerMinuteMinor = rate;
        this.maxCallSeconds = seconds;
        this.updatedBy = actor;
    }

    public long getRatePerMinuteMinor() {
        return ratePerMinuteMinor;
    }

    public int getMaxCallSeconds() {
        return maxCallSeconds;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
