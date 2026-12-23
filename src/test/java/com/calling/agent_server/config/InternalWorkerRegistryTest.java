package com.calling.agent_server.config;

import com.calling.agent_server.config.InternalWorkerProperties.InboundRoute;
import com.calling.agent_server.config.InternalWorkerProperties.Worker;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InternalWorkerRegistryTest {

    private static final String TOKEN_A = "test-worker-a-credential-0123456789012345";
    private static final String TOKEN_B = "test-worker-b-credential-0123456789012345";
    private static final String ACCOUNT = "AC" + "a".repeat(32);
    private static final String NUMBER = "+919000000001";

    @Test
    void rejectsAmbiguousRoutesAndDuplicateCredentials() {
        InboundRoute route = route(UUID.randomUUID(), UUID.randomUUID());
        InboundRoute conflicting = route(UUID.randomUUID(), UUID.randomUUID());

        assertThatThrownBy(() -> new InternalWorkerRegistry(new InternalWorkerProperties(List.of(
                new Worker("first", TOKEN_A, List.of(route)), new Worker("second", TOKEN_B, List.of(conflicting))))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("one tenant and agent");
        assertThatThrownBy(() -> new InternalWorkerRegistry(new InternalWorkerProperties(List.of(
                new Worker("first", TOKEN_A, List.of(route)), new Worker("second", TOKEN_A, List.of(route))))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unique").hasMessageNotContaining(TOKEN_A);
    }

    @Test
    void allowsExplicitReplicaWorkersAndRejectsUnknownMappings() {
        InboundRoute route = route(UUID.randomUUID(), UUID.randomUUID());
        InternalWorkerRegistry registry = new InternalWorkerRegistry(new InternalWorkerProperties(List.of(
                new Worker("first", TOKEN_A, List.of(route)), new Worker("replica", TOKEN_B, List.of(route)))));

        assertThat(registry.introspect(TOKEN_A).getName()).isEqualTo("first");
        assertThat(registry.introspect(TOKEN_B).getName()).isEqualTo("replica");
        assertThat(registry.requireInboundRoute("replica", ACCOUNT, NUMBER)).isEqualTo(route);
        assertThat(registry.hasAccess("replica", route.tenantId(), route.agentId())).isTrue();
        assertThat(registry.hasAccess("replica", UUID.randomUUID(), route.agentId())).isFalse();
        assertThatThrownBy(() -> registry.requireInboundRoute("first", ACCOUNT, "+919000000099"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> registry.introspect("invalid-worker-token"))
                .isInstanceOf(BadOpaqueTokenException.class);
    }

    @Test
    void unconfiguredWorkerRegistryRejectsEveryCredential() {
        InternalWorkerRegistry registry = new InternalWorkerRegistry(new InternalWorkerProperties(null));
        assertThatThrownBy(() -> registry.introspect(TOKEN_A)).isInstanceOf(BadOpaqueTokenException.class);
    }

    private InboundRoute route(UUID tenantId, UUID agentId) {
        return new InboundRoute(tenantId, agentId, ACCOUNT, NUMBER);
    }
}
