package com.calling.agent_server.agent.service;

import com.calling.agent_server.agent.entity.Agent;
import com.calling.agent_server.config.InternalWorkerRegistry;
import com.calling.agent_server.config.OutboundProperties.Route;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.util.UUID;

@Component
public class AgentProvisioner {
    private final InternalWorkerRegistry workers;
    private final String token;
    private final ElevenLabsClient provider;

    public AgentProvisioner(InternalWorkerRegistry workers, @Value("${JAVA_DISPATCH_TOKEN:}") String token,
                            ElevenLabsClient provider) {
        this.workers = workers;
        this.token = token;
        this.provider = provider;
    }

    public record Runtime(String provider, String providerAgentId, String voiceId, String language,
                          String systemPrompt, String openingMessage) {}

    public record Request(UUID tenantId, UUID agentId, String workerId, String title, Runtime runtime) {}

    public record Plan(Route route, Request request) {}

    public Plan prepare(Agent agent) {
        UUID tenant = agent.getTenant().getId();
        Route route = workers.outboundRoute(tenant, agent.getId())
                .orElseThrow(() -> unavailable("No outbound worker route for this agent"));
        if (token.length() < 32) {
            throw unavailable("Outbound dispatch credentials are missing");
        }
        if (agent.getProvisionedWorkerId() != null && !route.workerId().equals(agent.getProvisionedWorkerId())) {
            throw unavailable("The provisioned agent belongs to a different worker");
        }
        var settings = agent.getSettings();
        String voice = settings.path("voiceId").asString();
        String language = settings.has("language") ? settings.path("language").asString() : "en";
        if (!"ELEVENLABS".equals(settings.path("provider").asString())
                || !voice.matches("[a-zA-Z0-9_-]{1,128}") || !language.matches("en|hi")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Set provider ELEVENLABS, a valid voiceId and language en or hi");
        }
        var runtime = new Runtime("ELEVENLABS", agent.getProviderAgentId(), voice, language,
                agent.getSystemPrompt(), agent.getOpeningMessage());
        return new Plan(route, new Request(tenant, agent.getId(), route.workerId(), agent.getTitle(), runtime));
    }

    public boolean ready(Agent agent) {
        if (!agent.isRuntimeReady()) return false;
        try {
            prepare(agent);
            return true;
        } catch (ResponseStatusException unavailable) {
            return false;
        }
    }

    public String synchronize(Plan plan) {
        return provider.synchronize(plan.request());
    }

    private ResponseStatusException unavailable(String detail) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, detail);
    }
}
