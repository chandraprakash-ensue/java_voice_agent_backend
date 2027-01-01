package com.calling.agent_server.call.service;

import com.calling.agent_server.call.entity.OutboundBatch.Reason;
import com.calling.agent_server.call.repository.OutboundBatchRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@ConditionalOnProperty(name = "app.outbound.bulk-enabled", havingValue = "true")
public class BatchScheduler {
    private static final Logger log = LoggerFactory.getLogger(BatchScheduler.class);
    private final OutboundBatchRepository batches;
    private final BatchService service;

    public BatchScheduler(OutboundBatchRepository batches, BatchService service) {
        this.batches = batches;
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${app.outbound.batch-interval-ms:2000}")
    public void tick() {
        for (var candidate : batches.overdue(java.time.Instant.now())) {
            if (service.flagOverdue(candidate.getTenantId(), candidate.getBatchId())) {
                log.warn("Batch {} awaiting outbound reconciliation", candidate.getBatchId());
            }
        }
        for (var candidate : batches.candidates()) {
            try {
                service.admit(candidate.getTenantId(), candidate.getBatchId());
            } catch (ResponseStatusException ex) {
                service.pauseIfWaiting(candidate.getTenantId(), candidate.getBatchId(),
                        ex.getStatusCode().value() == 402 ? Reason.FUNDS : Reason.ROUTE_UNAVAILABLE);
            } catch (RuntimeException ex) {
                log.warn("Batch {} admission failed with {}", candidate.getBatchId(), ex.getClass().getSimpleName());
            }
        }
    }
}
