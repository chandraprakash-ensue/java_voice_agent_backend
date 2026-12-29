package com.calling.agent_server.wallet.entity;

import com.calling.agent_server.user.entity.User;
import jakarta.persistence.*;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

@Entity
@Table(name = "wallet_settings")
public class WalletSettings {
    @Id
    private Boolean singleton;

    @Column(nullable = false)
    private boolean enabled;

    @Column(length = 3)
    private String currency;

    @Column(name = "rate_per_minute_minor")
    private Long ratePerMinuteMinor;

    @Column(name = "max_call_seconds", nullable = false)
    private int maxCallSeconds;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private User updatedBy;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected WalletSettings() {
    }

    public void update(boolean enabled, String currency, long rate, int seconds, User actor) {
        this.enabled = enabled;
        this.currency = currency;
        this.ratePerMinuteMinor = rate;
        this.maxCallSeconds = seconds;
        this.updatedBy = actor;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getCurrency() {
        return currency;
    }

    public Long getRatePerMinuteMinor() {
        return ratePerMinuteMinor;
    }

    public int getMaxCallSeconds() {
        return maxCallSeconds;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
