package com.calling.agent_server.auth.repository;

import com.calling.agent_server.auth.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
    @Query("select token.session.id from RefreshToken token where token.tokenHash = :hash")
    Optional<UUID> findSessionIdByHash(String hash);

    Optional<RefreshToken> findByTokenHash(String hash);
}
