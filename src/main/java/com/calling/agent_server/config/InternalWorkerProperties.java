package com.calling.agent_server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.UUID;

@ConfigurationProperties(prefix = "app.internal")
public record InternalWorkerProperties(List<Worker> workers) {

    public InternalWorkerProperties {
        workers = workers == null ? List.of() : List.copyOf(workers);
    }

    public record Worker(String id, String token, List<InboundRoute> routes) {
        @Override
        public String toString() {
            return "Worker[id=" + id + ", token=REDACTED]";
        }
    }

    public record InboundRoute(
            UUID tenantId,
            UUID agentId,
            String twilioAccountSid,
            String calledNumber
    ) {
    }
}
