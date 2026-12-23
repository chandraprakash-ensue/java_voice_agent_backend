package com.calling.agent_server.call.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "call_turns", uniqueConstraints = @UniqueConstraint(
        name = "call_turns_unique", columnNames = {"call_id", "turn_index"}))
public class CallTurn {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "call_id", nullable = false, updatable = false)
    private CallLog callLog;

    @Column(name = "turn_index", nullable = false)
    private int turnIndex;

    @Column(name = "user_text", nullable = false, columnDefinition = "TEXT")
    private String userText = "";

    @Column(name = "agent_text", nullable = false, columnDefinition = "TEXT")
    private String agentText = "";

    @Column(columnDefinition = "TEXT")
    private String intent;

    @Column(name = "node_before", columnDefinition = "TEXT")
    private String nodeBefore;

    @Column(name = "node_after", columnDefinition = "TEXT")
    private String nodeAfter;

    @Column(name = "response_seconds", columnDefinition = "NUMERIC")
    private BigDecimal responseSeconds;

    @Column(name = "route_ms", columnDefinition = "NUMERIC")
    private BigDecimal routeMs;

    @Column(nullable = false)
    private boolean interrupted;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CallTurn() {
    }

    public CallTurn(CallLog callLog, int turnIndex) {
        this.callLog = Objects.requireNonNull(callLog);
        this.turnIndex = turnIndex;
    }

    public UUID getId() {
        return id;
    }

    public CallLog getCallLog() {
        return callLog;
    }

    public int getTurnIndex() {
        return turnIndex;
    }

    public String getUserText() {
        return userText;
    }

    public void setUserText(String userText) {
        this.userText = userText;
    }

    public String getAgentText() {
        return agentText;
    }

    public void setAgentText(String agentText) {
        this.agentText = agentText;
    }

    public String getIntent() {
        return intent;
    }

    public void setIntent(String intent) {
        this.intent = intent;
    }

    public String getNodeBefore() {
        return nodeBefore;
    }

    public void setNodeBefore(String nodeBefore) {
        this.nodeBefore = nodeBefore;
    }

    public String getNodeAfter() {
        return nodeAfter;
    }

    public void setNodeAfter(String nodeAfter) {
        this.nodeAfter = nodeAfter;
    }

    public BigDecimal getResponseSeconds() {
        return responseSeconds;
    }

    public void setResponseSeconds(BigDecimal responseSeconds) {
        this.responseSeconds = responseSeconds;
    }

    public BigDecimal getRouteMs() {
        return routeMs;
    }

    public void setRouteMs(BigDecimal routeMs) {
        this.routeMs = routeMs;
    }

    public boolean isInterrupted() {
        return interrupted;
    }

    public void setInterrupted(boolean interrupted) {
        this.interrupted = interrupted;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
