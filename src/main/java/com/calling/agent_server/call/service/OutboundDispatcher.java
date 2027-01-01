package com.calling.agent_server.call.service;

import com.calling.agent_server.call.repository.CallLogRepository;
import com.calling.agent_server.config.InternalWorkerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;

@Component
public class OutboundDispatcher {
    private static final Logger log = LoggerFactory.getLogger(OutboundDispatcher.class);
    private final DispatchClaims claims;
    private final CallLogRepository calls;
    private final InternalWorkerRegistry workers;
    private final String token;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3)).build();

    public OutboundDispatcher(CallLogRepository calls, InternalWorkerRegistry workers,
                              @Value("${JAVA_DISPATCH_TOKEN:}") String token, DispatchClaims claims) {
        this.claims = claims;
        this.calls = calls;
        this.workers = workers;
        this.token = token;
    }

    @Scheduled(fixedDelayString = "${app.outbound.dispatch-interval-ms:2000}")
    void dispatch() {
        if (!workers.hasOutboundRoutes() || token.length() < 32) {
            return;
        }
        for (var call : calls.findPendingOutbound()) {
            var claim = claims.claim(call);
            if (claim == null) continue;
            var route = workers.outboundRoute(call.getTenantId(), call.getAgentId());
            if (route.isEmpty() || !route.get().workerId().equals(call.getWorkerId())
                    || !route.get().callerNumber().equals(call.getFromNumber())) {
                claims.complete(call, claim, false);
                continue;
            }
            var body = new LinkedHashMap<String, Object>();
            body.put("callId", call.getId());
            body.put("tenantId", call.getTenantId());
            body.put("agentId", call.getAgentId());
            body.put("workerId", call.getWorkerId());
            body.put("to_number", call.getToNumber());
            body.put("from_number", call.getFromNumber());
            body.put("customer_name", call.getCustomerName());
            body.put("company_name", call.getCompanyName());
            if (call.getRuntime() == null) {
                claims.complete(call, claim, false);
                log.warn("Outbound call {} has no provisioned runtime", call.getId());
                continue;
            }
            body.put("runtime", json.readTree(call.getRuntime()));
            if (call.getMaxDurationSeconds() != null) {
                body.put("maxDurationSeconds", call.getMaxDurationSeconds());
            }

            URI url = route.get().workerUrl().resolve("/dialout");
            try {
                var request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(18))
                        .header("Authorization", "Bearer " + token)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
                var result = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (result.statusCode() == 202) {
                    claims.complete(call, claim, call.getId().toString().equals(json.readTree(result.body()).path("callId").asText()));
                } else {
                    if (result.statusCode() < 500 && result.statusCode() != 429) claims.complete(call, claim, false);
                    log.warn("Outbound dispatch for {} returned HTTP {}", call.getId(), result.statusCode());
                }
            } catch (IOException e) {
                // The worker journals the call ID before contacting Twilio. Replay only to the same worker.
                log.warn("Outbound dispatch response unavailable for {}", call.getId());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
