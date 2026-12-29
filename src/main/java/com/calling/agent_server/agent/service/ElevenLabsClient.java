package com.calling.agent_server.agent.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Component
public class ElevenLabsClient {
    private final String apiKey;
    private final URI base;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    @org.springframework.beans.factory.annotation.Autowired
    public ElevenLabsClient(@Value("${ELEVENLABS_API_KEY:}") String apiKey) {
        this(apiKey, URI.create("https://api.elevenlabs.io/v1/convai/agents/"));
    }

    ElevenLabsClient(String apiKey, URI base) {
        this.apiKey = apiKey.strip();
        this.base = base;
    }

    public String synchronize(AgentProvisioner.Request request) {
        if (apiKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Java ElevenLabs credentials unavailable");
        }
        var runtime = request.runtime();
        String existing = runtime.providerAgentId();
        if (existing != null && !existing.matches("[A-Za-z0-9_-]{1,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid provider agent ID");
        }
        var conversation = Map.of(
                "agent", Map.of("prompt", Map.of("prompt", runtime.systemPrompt()),
                        "first_message", runtime.openingMessage(), "language", runtime.language()),
                "tts", Map.of("voice_id", runtime.voiceId()));
        var payload = Map.of("name", request.title(), "tags", List.of(request.tenantId(), request.agentId()),
                "conversation_config", conversation);
        var call = HttpRequest.newBuilder(base.resolve(existing == null ? "create" : existing))
                .header("xi-api-key", apiKey).header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(15))
                .method(existing == null ? "POST" : "PATCH", HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
                .build();
        try {
            var response = http.send(call, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401 || response.statusCode() == 403) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "ElevenLabs authorization failed");
            }
            if (response.statusCode() == 400 || response.statusCode() == 422) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ElevenLabs rejected the agent configuration");
            }
            if (response.statusCode() == 200) {
                String id = json.readTree(response.body()).path("agent_id").asString();
                if (id.matches("[A-Za-z0-9_-]{1,128}") && (existing == null || existing.equals(id))) {
                    return id;
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (IOException | tools.jackson.core.JacksonException ex) {
            // The provider may have accepted a create before the response was lost.
        }
        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Provider synchronization could not be confirmed");
    }
}
