package com.calling.agent_server.wallet.entity;

import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.wallet.enums.WalletTransactionKind;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "wallet_transactions")
public class WalletTransaction {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false, updatable = false)
    private Wallet wallet;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12, updatable = false)
    private WalletTransactionKind kind;

    @Column(name = "amount_minor", nullable = false, updatable = false)
    private long amountMinor;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "call_id", updatable = false)
    private WalletHold hold;

    @Column(name = "credit_key", length = 128, updatable = false)
    private String creditKey;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "credited_by", updatable = false)
    private User creditedBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected WalletTransaction() {
    }

    public static WalletTransaction credit(Wallet wallet, long amount, String key, User actor) {
        WalletTransaction entry = new WalletTransaction();
        entry.wallet = wallet;
        entry.kind = WalletTransactionKind.CREDIT;
        entry.amountMinor = amount;
        entry.creditKey = key;
        entry.creditedBy = actor;
        return entry;
    }

    public static WalletTransaction forCall(WalletHold hold, WalletTransactionKind kind, long amount) {
        WalletTransaction entry = new WalletTransaction();
        entry.wallet = hold.getWallet();
        entry.kind = kind;
        entry.amountMinor = amount;
        entry.hold = hold;
        return entry;
    }

    public UUID getId() {
        return id;
    }

    public WalletTransactionKind getKind() {
        return kind;
    }

    public long getAmountMinor() {
        return amountMinor;
    }

    public UUID getCallId() {
        return hold == null ? null : hold.getCallId();
    }

    public String getCreditKey() {
        return creditKey;
    }

    public UUID getCreditedById() {
        return creditedBy == null ? null : creditedBy.getId();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
