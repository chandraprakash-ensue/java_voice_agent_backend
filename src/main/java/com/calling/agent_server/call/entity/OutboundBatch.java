package com.calling.agent_server.call.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbound_batches")
public class OutboundBatch {
    public enum Status { QUEUED, RUNNING, PAUSED, CANCELING, CANCELED, COMPLETED }
    public enum Reason { USER, FUNDS, BUDGET, POLICY_CHANGED, AGENT_UNAVAILABLE, ROUTE_UNAVAILABLE, RECONCILIATION }

    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID tenantId;
    private UUID agentId;
    private UUID createdBy;
    private String idempotencyKey;
    private String requestHash;
    private String currency;
    private long maxSpendMinor;
    private long ratePerMinuteMinor;
    private int maxCallSeconds;
    private String runtimeFingerprint;
    @Enumerated(EnumType.STRING)
    private Status status = Status.QUEUED;
    @Enumerated(EnumType.STRING)
    private Reason pauseReason;
    @Version private long version;
    @CreationTimestamp private Instant createdAt;
    @UpdateTimestamp private Instant updatedAt;
    private Instant finishedAt;

    protected OutboundBatch() {}

    public OutboundBatch(UUID tenant, UUID actor, UUID agent, String key, String hash, String currency,
                         long limit, long rate, int seconds, String fingerprint) {
        tenantId = tenant;
        createdBy = actor;
        agentId = agent;
        idempotencyKey = key;
        requestHash = hash;
        this.currency = currency;
        maxSpendMinor = limit;
        approveTerms(rate, seconds, fingerprint);
    }

    public void approveTerms(long rate, int seconds, String fingerprint) {
        ratePerMinuteMinor = rate;
        maxCallSeconds = seconds;
        runtimeFingerprint = fingerprint;
        status = Status.QUEUED;
        pauseReason = null;
    }

    public void pause(Reason reason) {
        if (status != Status.CANCELING && !finished()) {
            status = Status.PAUSED;
            pauseReason = reason;
        }
    }

    public void admit() { status = Status.RUNNING; }

    public void cancel(boolean active) {
        pauseReason = null;
        status = active ? Status.CANCELING : Status.CANCELED;
        if (!active) finishedAt = Instant.now();
    }

    public void settled(boolean waiting) {
        if (status == Status.CANCELING) cancel(false);
        else if (!waiting) {
            status = Status.COMPLETED;
            pauseReason = null;
            finishedAt = Instant.now();
        }
    }

    public boolean finished() { return status == Status.COMPLETED || status == Status.CANCELED; }
    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getAgentId() { return agentId; }
    public UUID getCreatedBy() { return createdBy; }
    public String getRequestHash() { return requestHash; }
    public String getCurrency() { return currency; }
    public long getMaxSpendMinor() { return maxSpendMinor; }
    public long getRatePerMinuteMinor() { return ratePerMinuteMinor; }
    public int getMaxCallSeconds() { return maxCallSeconds; }
    public String getRuntimeFingerprint() { return runtimeFingerprint; }
    public Status getStatus() { return status; }
    public Reason getPauseReason() { return pauseReason; }
    public long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
}
