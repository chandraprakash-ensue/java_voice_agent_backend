package com.calling.agent_server.config;

import com.calling.agent_server.config.InternalWorkerProperties.InboundRoute;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public final class InternalWorkerRegistry implements OpaqueTokenIntrospector {

    public static final String CALL_AUTHORITY = "SCOPE_internal_calls";
    private final Map<String, Worker> workers;
    private final Map<Assignment, OutboundProperties.Route> outboundRoutes;

    public InternalWorkerRegistry(InternalWorkerProperties properties) {
        this(properties, new OutboundProperties(List.of()));
    }

    public InternalWorkerRegistry(InternalWorkerProperties properties, OutboundProperties outbound) {
        Map<String, Worker> configuredWorkers = new HashMap<>();
        Set<String> credentials = new HashSet<>();
        Map<RouteKey, Assignment> globalRoutes = new HashMap<>();

        for (InternalWorkerProperties.Worker configured : properties.workers()) {
            if (configured.id() == null || configured.id().isBlank()
                    || configuredWorkers.containsKey(configured.id())) {
                throw new IllegalArgumentException("Internal worker IDs must be nonblank and unique");
            }
            if (configured.token() == null || !configured.token().matches("[A-Za-z0-9_-]{32,}")) {
                throw new IllegalArgumentException("Internal worker credential must be a URL-safe opaque token of at least 32 characters");
            }
            byte[] tokenDigest = digest(configured.token());
            if (!credentials.add(HexFormat.of().formatHex(tokenDigest))) {
                throw new IllegalArgumentException("Internal worker credentials must be unique");
            }
            List<InboundRoute> inbound = configured.routes() == null ? List.of() : configured.routes();
            if (inbound.isEmpty() && outbound.routes().stream().noneMatch(route -> configured.id().equals(route.workerId()))) {
                throw new IllegalArgumentException("Each internal worker must have at least one inbound route");
            }

            Map<RouteKey, InboundRoute> routes = new HashMap<>();
            for (InboundRoute route : inbound) {
                validateRoute(route);
                RouteKey key = new RouteKey(route.twilioAccountSid(), route.calledNumber());
                Assignment assignment = new Assignment(route.tenantId(), route.agentId());
                Assignment previous = globalRoutes.putIfAbsent(key, assignment);
                if (previous != null && !previous.equals(assignment)) {
                    throw new IllegalArgumentException("An inbound account and called number must map to one tenant and agent");
                }
                if (routes.putIfAbsent(key, route) != null) {
                    throw new IllegalArgumentException("Duplicate inbound route for internal worker");
                }
            }
            configuredWorkers.put(configured.id(), new Worker(tokenDigest, Map.copyOf(routes)));
        }
        workers = Map.copyOf(configuredWorkers);
        Map<Assignment, OutboundProperties.Route> routes = new HashMap<>();
        for (var route : outbound.routes()) {
            var url = route.workerUrl();
            if (route.tenantId() == null || route.agentId() == null || route.workerId() == null
                    || !workers.containsKey(route.workerId()) || route.callerNumber() == null
                    || !route.callerNumber().matches("\\+[1-9][0-9]{1,14}") || url == null || url.getHost() == null
                    || !Set.of("http", "https").contains(url.getScheme()) || url.getUserInfo() != null
                    || url.getQuery() != null || url.getFragment() != null || url.getPort() > 65535
                    || !url.getPath().matches("/?")) {
                throw new IllegalArgumentException("Invalid outbound worker route");
            }
            if (routes.putIfAbsent(new Assignment(route.tenantId(), route.agentId()), route) != null) {
                throw new IllegalArgumentException("Duplicate outbound route for tenant and agent");
            }
        }
        outboundRoutes = Map.copyOf(routes);
    }

    @Override
    public OAuth2AuthenticatedPrincipal introspect(String token) {
        byte[] presentedDigest = digest(token);
        String workerId = null;
        for (Map.Entry<String, Worker> entry : workers.entrySet()) {
            if (MessageDigest.isEqual(entry.getValue().tokenDigest(), presentedDigest)) {
                workerId = entry.getKey();
            }
        }
        if (workerId == null) {
            throw new BadOpaqueTokenException("Invalid internal worker credential");
        }
        return new DefaultOAuth2AuthenticatedPrincipal(workerId, Map.of("sub", workerId),
                List.of(new SimpleGrantedAuthority(CALL_AUTHORITY)));
    }

    public InboundRoute requireInboundRoute(String workerId, String accountSid, String calledNumber) {
        InboundRoute route = requireWorker(workerId).routes().get(new RouteKey(accountSid, calledNumber));
        if (route == null) {
            throw new AccessDeniedException("No authorized inbound route");
        }
        return route;
    }

    public Set<UUID> authorizedAgentIds(String workerId) {
        Set<UUID> ids = requireWorker(workerId).routes().values().stream()
                .map(InboundRoute::agentId).collect(Collectors.toSet());
        outboundRoutes.values().stream().filter(route -> route.workerId().equals(workerId))
                .map(OutboundProperties.Route::agentId).forEach(ids::add);
        return ids;
    }

    public Optional<OutboundProperties.Route> outboundRoute(UUID tenantId, UUID agentId) {
        return Optional.ofNullable(outboundRoutes.get(new Assignment(tenantId, agentId)));
    }

    public boolean hasOutboundRoutes() {
        return !outboundRoutes.isEmpty();
    }

    public boolean hasAccess(String workerId, UUID tenantId, UUID agentId) {
        return requireWorker(workerId).routes().values().stream()
                .anyMatch(route -> route.tenantId().equals(tenantId) && route.agentId().equals(agentId));
    }

    private Worker requireWorker(String workerId) {
        Worker worker = workers.get(workerId);
        if (worker == null) {
            throw new AccessDeniedException("Unknown internal worker");
        }
        return worker;
    }

    private static void validateRoute(InboundRoute route) {
        if (route == null || route.tenantId() == null || route.agentId() == null
                || route.twilioAccountSid() == null || !route.twilioAccountSid().matches("AC[0-9a-fA-F]{32}")
                || route.calledNumber() == null || !route.calledNumber().matches("\\+[1-9][0-9]{1,14}")) {
            throw new IllegalArgumentException("An inbound route requires valid tenant and agent UUIDs, a Twilio account SID and an E.164 called number");
        }
    }

    private static byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record RouteKey(String accountSid, String calledNumber) {}

    private record Assignment(UUID tenantId, UUID agentId) {}

    private record Worker(byte[] tokenDigest, Map<RouteKey, InboundRoute> routes) {}
}
