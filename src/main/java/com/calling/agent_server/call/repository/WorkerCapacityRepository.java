package com.calling.agent_server.call.repository;

import com.calling.agent_server.call.entity.WorkerCapacity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import java.util.Optional;
import java.util.UUID;

public interface WorkerCapacityRepository extends JpaRepository<WorkerCapacity, String> {
    @Modifying
    @Query(value = """
            INSERT INTO voice_agent_platform.outbound_worker_capacity(worker_id)
            VALUES (:worker) ON CONFLICT (worker_id) DO NOTHING
            """, nativeQuery = true)
    void ensureConfiguredWorker(String worker);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<WorkerCapacity> findLockedByWorkerId(String worker);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<WorkerCapacity> findLockedByActiveCallId(UUID call);
}
