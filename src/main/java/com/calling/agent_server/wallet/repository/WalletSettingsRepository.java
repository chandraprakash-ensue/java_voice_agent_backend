package com.calling.agent_server.wallet.repository;

import com.calling.agent_server.wallet.entity.WalletSettings;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;

public interface WalletSettingsRepository extends JpaRepository<WalletSettings, Boolean> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<WalletSettings> findForUpdateBySingleton(boolean singleton);

    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<WalletSettings> findForReservationBySingleton(boolean singleton);
}
