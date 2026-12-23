package com.calling.agent_server.call.entity;

import com.calling.agent_server.call.enums.CallTranscriptRole;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "call_transcript_lines", uniqueConstraints = @UniqueConstraint(
        name = "transcript_lines_unique", columnNames = {"call_id", "seq"}))
public class CallTranscriptLine {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "call_id", nullable = false, updatable = false)
    private CallLog callLog;

    @Column(nullable = false)
    private int seq;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CallTranscriptRole role;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "offset_ms")
    private Long offsetMs;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CallTranscriptLine() {
    }

    public CallTranscriptLine(CallLog callLog, int seq, CallTranscriptRole role, String content) {
        this.callLog = Objects.requireNonNull(callLog);
        this.seq = seq;
        this.role = Objects.requireNonNull(role);
        this.content = Objects.requireNonNull(content);
    }

    public UUID getId() {
        return id;
    }

    public CallLog getCallLog() {
        return callLog;
    }

    public int getSeq() {
        return seq;
    }

    public CallTranscriptRole getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    public Long getOffsetMs() {
        return offsetMs;
    }

    public void setOffsetMs(Long offsetMs) {
        this.offsetMs = offsetMs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
