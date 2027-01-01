package com.calling.agent_server.call.entity;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "outbound_worker_capacity")
public class WorkerCapacity {
    @Id private String workerId;
    private UUID activeCallId;

    protected WorkerCapacity() {}
    public boolean busy() { return activeCallId != null; }
    public void occupy(UUID id) { activeCallId = id; }
    public void release() { activeCallId = null; }
}
