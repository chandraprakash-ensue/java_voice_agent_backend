package com.calling.agent_server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@ConfigurationProperties("app.outbound")
public record OutboundProperties(List<Route> routes) {
    public OutboundProperties {
        routes = routes == null ? List.of() : List.copyOf(routes);
    }

    public record Route(UUID tenantId, UUID agentId, String workerId, String callerNumber, URI workerUrl) {}
}
