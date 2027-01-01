package com.calling.agent_server.call.entity;

import com.calling.agent_server.call.dto.InitiateCallRequest;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbound_batch_items")
public class OutboundBatchItem {
    public enum State { WAITING, ADMITTED, FINISHED, CANCELED }

    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID tenantId;
    private UUID batchId;
    private int position;
    private String toNumber;
    private String customerName;
    private String companyName;
    @Enumerated(EnumType.STRING)
    private State state = State.WAITING;
    private UUID callId;
    private Instant admittedAt;

    protected OutboundBatchItem() {}

    public OutboundBatchItem(OutboundBatch batch, int position, InitiateCallRequest request) {
        tenantId = batch.getTenantId();
        batchId = batch.getId();
        this.position = position;
        toNumber = request.toNumber();
        customerName = request.customerName();
        companyName = request.companyName();
    }

    public InitiateCallRequest request(UUID agentId) {
        return new InitiateCallRequest(agentId, toNumber, customerName, companyName);
    }

    public void admit(UUID id) {
        callId = id;
        admittedAt = Instant.now();
        state = State.ADMITTED;
    }

    public void finish() { state = State.FINISHED; }
    public void cancel() { if (state == State.WAITING) state = State.CANCELED; }
    public UUID getId() { return id; }
    public UUID getBatchId() { return batchId; }
    public UUID getCallId() { return callId; }
    public String getToNumber() { return toNumber; }
    public int getPosition() { return position; }
    public State getState() { return state; }
}
