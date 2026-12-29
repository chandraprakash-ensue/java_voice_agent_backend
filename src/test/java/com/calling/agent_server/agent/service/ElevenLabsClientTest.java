package com.calling.agent_server.agent.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ElevenLabsClientTest {
    private AgentProvisioner.Request request(String externalId) {
        return new AgentProvisioner.Request(UUID.randomUUID(), UUID.randomUUID(), "worker", "Sales",
                new AgentProvisioner.Runtime("ELEVENLABS", externalId, "voice_a", "en", "Help the caller", "Hello"));
    }

    @Test
    void createsAndUpdatesThroughProviderWithTrustedConfiguration() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var requests = new ArrayList<String>();
        var mapper = JsonMapper.builder().build();
        server.createContext("/v1/convai/agents/", exchange -> {
            var body = mapper.readTree(exchange.getRequestBody());
            var config = body.path("conversation_config");
            boolean valid = "test-key".equals(exchange.getRequestHeaders().getFirst("xi-api-key"))
                    && "Sales".equals(body.path("name").asString())
                    && "voice_a".equals(config.at("/tts/voice_id").asString())
                    && "Hello".equals(config.at("/agent/first_message").asString())
                    && "Help the caller".equals(config.at("/agent/prompt/prompt").asString());
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            byte[] output = "{\"agent_id\":\"agent_a\"}".getBytes();
            exchange.sendResponseHeaders(valid ? 200 : 422, output.length);
            exchange.getResponseBody().write(output);
            exchange.close();
        });
        server.start();
        try {
            var base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/convai/agents/");
            var client = new ElevenLabsClient("test-key", base);
            assertThat(client.synchronize(request(null))).isEqualTo("agent_a");
            assertThat(client.synchronize(request("agent_a"))).isEqualTo("agent_a");
            assertThat(requests).containsExactly("POST /v1/convai/agents/create", "PATCH /v1/convai/agents/agent_a");
            assertThatThrownBy(() -> client.synchronize(request("other"))).isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("502");
            assertThatThrownBy(() -> new ElevenLabsClient("", base).synchronize(request(null)))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("503");
            assertThat(requests).hasSize(3);
        } finally {
            server.stop(0);
        }
    }
}
