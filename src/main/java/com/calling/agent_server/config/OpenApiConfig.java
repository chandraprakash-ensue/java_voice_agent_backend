package com.calling.agent_server.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("dev")
public class OpenApiConfig {

    public static final String BEARER_AUTH = "bearerAuth";
    public static final String WORKER_AUTH = "workerAuth";

    @Bean
    public OpenAPI agentServerOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Voice Agent Platform API")
                        .version("v1"))
                .components(new Components().addSecuritySchemes(BEARER_AUTH,
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Use the access token returned by the login endpoint."))
                        .addSecuritySchemes(WORKER_AUTH, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("Opaque worker token")
                                .description("Use the dedicated credential configured for the internal voice worker.")));
    }
}
