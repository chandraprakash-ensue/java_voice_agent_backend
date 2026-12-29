package com.calling.agent_server.wallet.repository;

import com.calling.agent_server.wallet.entity.WalletHold;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;
import java.util.UUID;

public interface WalletHoldRepository extends JpaRepository<WalletHold, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<WalletHold> findLockedByCallIdAndWallet_TenantIdAndSettledAtIsNull(UUID callId, UUID tenantId);

    boolean existsByCallIdAndSettledAtIsNull(UUID callId);
}
