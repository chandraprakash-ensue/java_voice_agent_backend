package com.calling.agent_server.wallet.repository;

import com.calling.agent_server.wallet.entity.WalletTransaction;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface WalletTransactionRepository extends JpaRepository<WalletTransaction, UUID> {
    Optional<WalletTransaction> findByWallet_TenantIdAndCreditKey(UUID tenantId, String creditKey);

    Page<WalletTransaction> findAllByWallet_TenantIdOrderByCreatedAtDescIdDesc(UUID tenantId, Pageable pageable);
}
