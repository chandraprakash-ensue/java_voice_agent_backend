package com.calling.agent_server.config;

import com.calling.agent_server.auth.controller.AuthController;
import jakarta.servlet.DispatcherType;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.DelegatingJwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    @Order(2)
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtAuthenticationConverter jwtAuthenticationConverter,
            Environment environment

    ) throws Exception {

        http
                .cors(Customizer.withDefaults())

                .csrf(AbstractHttpConfigurer::disable)

                .formLogin(AbstractHttpConfigurer::disable)

                .httpBasic(AbstractHttpConfigurer::disable)

                .sessionManagement(session -> session
                        .sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                .authorizeHttpRequests(auth -> {
                    if (environment.acceptsProfiles(Profiles.of("dev"))) {
                        auth.requestMatchers(
                                HttpMethod.GET,
                                "/swagger-ui.html",
                                "/swagger-ui/**",
                                "/v3/api-docs",
                                "/v3/api-docs/**",
                                "/v3/api-docs.yaml"
                        ).permitAll();
                    }

                    auth

                        .dispatcherTypeMatchers(
                                DispatcherType.ERROR
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/auth/register",
                                "/api/v1/auth/login",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/logout"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/auth/me"
                        ).hasAuthority("SCOPE_identity")

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/admin/tenants"
                        ).hasRole("SUPER_ADMIN")

                        .requestMatchers(
                                HttpMethod.PATCH,
                                "/api/v1/admin/tenants/*/review-status"
                        ).hasRole("SUPER_ADMIN")

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/agents"
                        ).hasRole("TENANT_ADMIN")

                        .requestMatchers(
                                    HttpMethod.PUT,
                                    "/api/v1/agents/*"
                        ).hasRole("TENANT_ADMIN")

                        .requestMatchers(
                                    HttpMethod.PATCH,
                                    "/api/v1/agents/*/status"
                        ).hasRole("TENANT_ADMIN")

                        .requestMatchers(
                                    HttpMethod.DELETE,
                                    "/api/v1/agents/*"
                        ).hasRole("TENANT_ADMIN")

                        .requestMatchers(
                                    HttpMethod.GET,
                                    "/api/v1/agents"
                        ).hasRole("TENANT_ADMIN")

                        .requestMatchers(
                                    HttpMethod.GET,
                                    "/api/v1/admin/tenants/*/agents"
                        ).hasRole("SUPER_ADMIN")

                        .requestMatchers(
                                HttpMethod.GET,
                                "/actuator/health",
                                "/actuator/prometheus"
                        ).permitAll()

                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/verification/*/send",
                                "/api/v1/auth/verification/*/confirm").hasRole("TENANT_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/call-batches", "/api/v1/call-batches/**").hasRole("TENANT_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/call-batches", "/api/v1/call-batches/*/pause",
                                "/api/v1/call-batches/*/resume", "/api/v1/call-batches/*/cancel").hasRole("TENANT_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/admin/tenants/*/call-batches",
                                "/api/v1/admin/tenants/*/call-batches/**").hasRole("SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/calls", "/api/v1/calls/**").hasRole("TENANT_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/calls").hasRole("TENANT_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/plans", "/api/v1/plans/*").hasRole("TENANT_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/admin/plans", "/api/v1/admin/plans/*").hasRole("SUPER_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/admin/plans").hasRole("SUPER_ADMIN")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/admin/plans/*").hasRole("SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/wallet", "/api/v1/wallet/transactions").hasRole("TENANT_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/admin/tenants/*/wallet/trial-review").hasRole("SUPER_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/admin/wallet/settings",
                                "/api/v1/admin/tenants/*/wallet", "/api/v1/admin/tenants/*/wallet/transactions",
                                "/api/v1/admin/tenants/*/wallet/pricing").hasRole("SUPER_ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/calls/*", "/api/v1/calls/*/recordings/*").hasRole("TENANT_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/admin/tenants/*/calls", "/api/v1/admin/tenants/*/calls/**").hasRole("SUPER_ADMIN")
                        .anyRequest().denyAll();
                })

                .oauth2ResourceServer(oauth2 ->
                        oauth2.jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                );

        return http.build();
    }

    @Bean
    public UrlBasedCorsConfigurationSource corsConfigurationSource(
            @Value("${app.auth.allowed-origins:http://localhost:5173}") List<String> authOrigins) {

        CorsConfiguration config = new CorsConfiguration();

        config.setAllowedOrigins(
                List.of("http://localhost:5173")
        );

        config.setAllowedMethods(
                List.of("GET", "POST", "PATCH", "PUT", "DELETE", "OPTIONS")
        );

        config.setAllowedHeaders(
                List.of("Authorization", "Content-Type", "Idempotency-Key")
        );

        config.setAllowCredentials(false);

        UrlBasedCorsConfigurationSource source =
                new UrlBasedCorsConfigurationSource();

        // The cookie endpoints accept only explicit browser origins. Bearer API CORS stays unchanged.
        CorsConfiguration sessions = new CorsConfiguration();
        sessions.setAllowedOrigins(authOrigins);
        sessions.setAllowedMethods(List.of("POST", "OPTIONS"));
        sessions.setAllowedHeaders(List.of("Content-Type", "Authorization", AuthController.CSRF_HEADER));
        sessions.setAllowCredentials(true);
        sessions.validateAllowCredentials();
        for (String path : List.of("login", "refresh", "logout")) {
            source.registerCorsConfiguration("/api/v1/auth/" + path, sessions);
        }
        source.registerCorsConfiguration("/api/**", config);

        return source;
    }

    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter scopedConverter = new JwtGrantedAuthoritiesConverter();

        JwtGrantedAuthoritiesConverter roleConverter = new JwtGrantedAuthoritiesConverter();

        roleConverter.setAuthoritiesClaimName("role");
        roleConverter.setAuthorityPrefix("ROLE_");

        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();

        converter.setJwtGrantedAuthoritiesConverter(
                new DelegatingJwtGrantedAuthoritiesConverter(
                        scopedConverter,
                        roleConverter
                )
        );

        return converter;
    }
}
