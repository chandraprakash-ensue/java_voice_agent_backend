package com.calling.agent_server.auth.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "session_id", nullable = false, updatable = false)
    private AuthSession session;

    @Column(nullable = false, length = 64, updatable = false)
    private String tokenHash;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant usedAt;

    protected RefreshToken() {}

    public RefreshToken(AuthSession session, String tokenHash, Instant createdAt) {
        this.session = session;
        this.tokenHash = tokenHash;
        this.createdAt = createdAt;
    }

    public boolean isUsed() {
        return usedAt != null;
    }

    public void markUsed(Instant instant) {
        usedAt = instant;
    }
}
