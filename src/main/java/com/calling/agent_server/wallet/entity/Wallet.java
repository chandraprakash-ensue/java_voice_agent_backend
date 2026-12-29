package com.calling.agent_server.wallet.entity;

import com.calling.agent_server.tenant.entity.Tenant;
import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "wallets")
public class Wallet {
    @Id
    @Column(name = "tenant_id")
    private UUID tenantId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", updatable = false)
    private Tenant tenant;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    @Column(name = "reserved_minor", nullable = false)
    private long reservedMinor;

    protected Wallet() {
    }

    public Wallet(Tenant tenant, String currency) {
        this.tenant = tenant;
        this.currency = currency;
    }

    public String getCurrency() {
        return currency;
    }

    public long getBalanceMinor() {
        return balanceMinor;
    }

    public long getReservedMinor() {
        return reservedMinor;
    }

    public long getAvailableMinor() {
        return balanceMinor - reservedMinor;
    }

    public void credit(long amount) {
        balanceMinor += amount;
    }

    public void reserve(long amount) {
        reservedMinor += amount;
    }

    public void settle(long reserved, long charged) {
        reservedMinor -= reserved;
        balanceMinor -= charged;
    }
}
