package com.calling.agent_server.agent.entity;

import com.calling.agent_server.agent.enums.AgentStatus;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.user.entity.User;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "agents")
public class Agent {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch =  FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false)
    private Tenant tenant;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(
            name = "system_prompt",
            nullable = false,
            columnDefinition = "TEXT"
    )
    private String systemPrompt;

    @Column(
            name = "opening_message",
            nullable = false,
            columnDefinition = "TEXT"
    )
    private String openingMessage;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AgentStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private JsonNode settings;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false)
    private User createdBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name="updated_at")
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(length = 128)
    private String providerAgentId;

    @Column(nullable = false, length = 20)
    private String provisioningStatus = "UNCONFIGURED";

    private Instant lastSyncedAt;
    private String provisionedWorkerId;

    public String getProviderAgentId() {
        return providerAgentId;
    }

    public String getProvisioningStatus() {
        return provisioningStatus;
    }

    public Instant getLastSyncedAt() {
        return lastSyncedAt;
    }

    public String getProvisionedWorkerId() {
        return provisionedWorkerId;
    }

    public boolean isRuntimeReady() {
        return status == AgentStatus.PUBLISHED && "READY".equals(provisioningStatus);
    }

    public void startSync() {
        provisioningStatus = "SYNCING";
    }

    public void failSync(boolean uncertain) {
        provisioningStatus = uncertain ? "UNCERTAIN" : "FAILED";
    }

    public void finishSync(String id, String workerId) {
        providerAgentId = id;
        provisionedWorkerId = workerId;
        lastSyncedAt = Instant.now();
        provisioningStatus = "READY";
        status = AgentStatus.PUBLISHED;
    }

    public void invalidateRuntime() {
        if (providerAgentId != null) provisioningStatus = "STALE";
    }

    public Agent() {

    }

    public UUID getId() {
        return id;
    }

    public Tenant getTenant() {
        return tenant;
    }

    public void setTenant(Tenant tenant) {
        this.tenant = tenant;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getSystemPrompt() {
        return systemPrompt;
    }

    public void setSystemPrompt(String systemPrompt) {
        this.systemPrompt = systemPrompt;
    }

    public String getOpeningMessage() {
        return openingMessage;
    }

    public void setOpeningMessage(String openingMessage) {
        this.openingMessage = openingMessage;
    }

    public JsonNode getSettings() {
        return settings;
    }

    public void setSettings(JsonNode settings) {
        this.settings = settings;
    }

    public AgentStatus getStatus() {
        return status;
    }

    public void setStatus(AgentStatus status) {
        this.status = status;
    }

    public User getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(User createdBy) {
        this.createdBy = createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void markUpdated() {
        this.updatedAt = Instant.now();
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public void markDeleted() {
        this.deletedAt = Instant.now();
    }
}
