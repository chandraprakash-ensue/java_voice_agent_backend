package com.calling.agent_server.call.entity;

import com.calling.agent_server.agent.entity.Agent;
import com.calling.agent_server.call.enums.CallDirection;
import com.calling.agent_server.call.enums.CallStatus;
import com.calling.agent_server.tenant.entity.Tenant;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "call_logs")
public class CallLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false, updatable = false)
    private Tenant tenant;

    // V7 enforces the agent's tenant association through the composite database foreign key.
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "agent_id", nullable = false, updatable = false)
    private Agent agent;

    @Column(name = "call_sid", columnDefinition = "TEXT", unique = true)
    private String callSid;

    @Column(name = "from_number", columnDefinition = "TEXT")
    private String fromNumber;

    @Column(name = "to_number", columnDefinition = "TEXT")
    private String toNumber;

    @Column(name = "customer_name", columnDefinition = "TEXT")
    private String customerName;

    @Column(name = "company_name", columnDefinition = "TEXT")
    private String companyName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CallDirection direction;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private CallStatus status = CallStatus.QUEUED;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "answered_at")
    private Instant answeredAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "duration_seconds", columnDefinition = "NUMERIC")
    private BigDecimal durationSeconds;

    @Column(name = "avg_response_seconds", columnDefinition = "NUMERIC")
    private BigDecimal avgResponseSeconds;

    @Column(name = "avg_route_ms", columnDefinition = "NUMERIC")
    private BigDecimal avgRouteMs;

    @Column(name = "turn_count", nullable = false)
    private int turnCount;

    @Column(columnDefinition = "TEXT")
    private String outcome;

    @Column(name = "failure_reason", columnDefinition = "TEXT")
    private String failureReason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private JsonNode metadata = JsonNodeFactory.instance.objectNode();

    @Column(name = "call_json_bucket", columnDefinition = "TEXT")
    private String callJsonBucket;

    @Column(name = "call_json_storage_key", columnDefinition = "TEXT")
    private String callJsonStorageKey;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected CallLog() {
    }

    public CallLog(Agent agent, CallDirection direction) {
        this.agent = Objects.requireNonNull(agent);
        this.tenant = Objects.requireNonNull(agent.getTenant());
        this.direction = Objects.requireNonNull(direction);
    }

    public UUID getId() {
        return id;
    }

    public Tenant getTenant() {
        return tenant;
    }

    public Agent getAgent() {
        return agent;
    }

    public String getCallSid() {
        return callSid;
    }

    public void setCallSid(String callSid) {
        this.callSid = callSid;
    }

    public String getFromNumber() {
        return fromNumber;
    }

    public void setFromNumber(String fromNumber) {
        this.fromNumber = fromNumber;
    }

    public String getToNumber() {
        return toNumber;
    }

    public void setToNumber(String toNumber) {
        this.toNumber = toNumber;
    }

    public String getCustomerName() {
        return customerName;
    }

    public void setCustomerName(String customerName) {
        this.customerName = customerName;
    }

    public String getCompanyName() {
        return companyName;
    }

    public void setCompanyName(String companyName) {
        this.companyName = companyName;
    }

    public CallDirection getDirection() {
        return direction;
    }

    public CallStatus getStatus() {
        return status;
    }

    public void setStatus(CallStatus status) {
        this.status = status;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getAnsweredAt() {
        return answeredAt;
    }

    public void setAnsweredAt(Instant answeredAt) {
        this.answeredAt = answeredAt;
    }

    public Instant getEndedAt() {
        return endedAt;
    }

    public void setEndedAt(Instant endedAt) {
        this.endedAt = endedAt;
    }

    public BigDecimal getDurationSeconds() {
        return durationSeconds;
    }

    public void setDurationSeconds(BigDecimal durationSeconds) {
        this.durationSeconds = durationSeconds;
    }

    public BigDecimal getAvgResponseSeconds() {
        return avgResponseSeconds;
    }

    public void setAvgResponseSeconds(BigDecimal avgResponseSeconds) {
        this.avgResponseSeconds = avgResponseSeconds;
    }

    public BigDecimal getAvgRouteMs() {
        return avgRouteMs;
    }

    public void setAvgRouteMs(BigDecimal avgRouteMs) {
        this.avgRouteMs = avgRouteMs;
    }

    public int getTurnCount() {
        return turnCount;
    }

    public void setTurnCount(int turnCount) {
        this.turnCount = turnCount;
    }

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public void setFailureReason(String failureReason) {
        this.failureReason = failureReason;
    }

    public JsonNode getMetadata() {
        return metadata;
    }

    public void setMetadata(JsonNode metadata) {
        this.metadata = metadata;
    }

    public String getCallJsonBucket() {
        return callJsonBucket;
    }

    public void setCallJsonBucket(String callJsonBucket) {
        this.callJsonBucket = callJsonBucket;
    }

    public String getCallJsonStorageKey() {
        return callJsonStorageKey;
    }

    public void setCallJsonStorageKey(String callJsonStorageKey) {
        this.callJsonStorageKey = callJsonStorageKey;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public void markDeleted() {
        if (deletedAt == null) {
            deletedAt = Instant.now();
        }
    }
}
