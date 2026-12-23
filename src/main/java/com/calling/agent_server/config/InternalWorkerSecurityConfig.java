package com.calling.agent_server.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(InternalWorkerProperties.class)
public class InternalWorkerSecurityConfig {

    @Bean
    InternalWorkerRegistry internalWorkerRegistry(InternalWorkerProperties properties) {
        return new InternalWorkerRegistry(properties);
    }

    @Bean
    @Order(1)
    SecurityFilterChain internalWorkerFilterChain(HttpSecurity http, InternalWorkerRegistry registry) throws Exception {
        return http.securityMatcher("/api/v1/internal/**")
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/v1/internal/calls")
                        .hasAuthority(InternalWorkerRegistry.CALL_AUTHORITY)
                        .requestMatchers(HttpMethod.GET, "/api/v1/internal/calls/by-sid/*")
                        .hasAuthority(InternalWorkerRegistry.CALL_AUTHORITY)
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/internal/calls/*")
                        .hasAuthority(InternalWorkerRegistry.CALL_AUTHORITY)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/internal/calls/*/turns/*")
                        .hasAuthority(InternalWorkerRegistry.CALL_AUTHORITY)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/internal/calls/*/transcript-lines/*")
                        .hasAuthority(InternalWorkerRegistry.CALL_AUTHORITY)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/internal/calls/*/recordings/*")
                        .hasAuthority(InternalWorkerRegistry.CALL_AUTHORITY)
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2.opaqueToken(opaque -> opaque.introspector(registry)))
                .build();
    }
}
