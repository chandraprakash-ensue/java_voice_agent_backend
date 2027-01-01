package com.calling.agent_server.wallet.entity;

import com.calling.agent_server.call.entity.CallLog;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "wallet_holds")
public class WalletHold {
    @Id
    @Column(name = "call_id")
    private UUID callId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "call_id", updatable = false)
    private CallLog call;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false, updatable = false)
    private Wallet wallet;

    @Column(name = "rate_per_minute_minor", nullable = false, updatable = false)
    private long ratePerMinuteMinor;

    @Column(name = "max_seconds", nullable = false, updatable = false)
    private int maxSeconds;

    @Column(name = "amount_minor", nullable = false, updatable = false)
    private long amountMinor;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "settled_at")
    private Instant settledAt;

    @Column(name = "charged_minor")
    private Long chargedMinor;

    protected WalletHold() {
    }

    public WalletHold(CallLog call, Wallet wallet, long rate, int maxSeconds, long amount) {
        this.call = call;
        this.wallet = wallet;
        this.ratePerMinuteMinor = rate;
        this.maxSeconds = maxSeconds;
        this.amountMinor = amount;
    }

    public UUID getCallId() {
        return callId;
    }

    public Wallet getWallet() {
        return wallet;
    }

    public long getRatePerMinuteMinor() {
        return ratePerMinuteMinor;
    }

    public int getMaxSeconds() {
        return maxSeconds;
    }

    public long getAmountMinor() {
        return amountMinor;
    }

    public Long getChargedMinor() { return chargedMinor; }

    public void settle(long charged) {
        this.chargedMinor = charged;
        this.settledAt = Instant.now();
    }
}
