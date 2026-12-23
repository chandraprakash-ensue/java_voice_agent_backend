package com.calling.agent_server.auth.service;

import com.calling.agent_server.auth.dto.LoginRequest;
import com.calling.agent_server.auth.dto.RegisterRequest;
import com.calling.agent_server.auth.exception.EmailAlreadyExistsException;
import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AuthIntegrationTest extends PostgresIntegrationTest {

    private static final String PASSWORD = "TestPassword123!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuthService authService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void swaggerUrlsAreDeniedOutsideDevelopment() throws Exception {
        for (String path : List.of("/swagger-ui.html", "/swagger-ui/index.html", "/v3/api-docs",
                "/v3/api-docs.yaml", "/v3/api-docs/swagger-config")) {
            mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
            mockMvc.perform(get(path).with(jwt().authorities(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))))
                    .andExpect(status().isForbidden());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"UPPER@example.test", "  SPACED@example.test  "})
    void registrationAndLoginUseNormalizedEmail(String input) throws Exception {
        String expected = input.trim().toLowerCase(Locale.ROOT);
        mockMvc.perform(post("/api/v1/auth/register").contentType("application/json")
                        .content(registrationJson(input)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(expected));

        assertThat(userRepository.findByEmailIgnoreCase(expected).orElseThrow().getEmail()).isEqualTo(expected);

        mockMvc.perform(post("/api/v1/auth/login").contentType("application/json")
                        .content(loginJson("  " + expected.toUpperCase(Locale.ROOT) + "  ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("TENANT_ADMIN"))
                .andExpect(jsonPath("$.tenantId").isNotEmpty())
                .andExpect(jsonPath("$.emailVerified").value(false));
    }

    @Test
    void duplicateRegistrationWithDifferentCaseReturnsConflict() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register").contentType("application/json")
                        .content(registrationJson("owner@example.test")))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/auth/register").contentType("application/json")
                        .content(registrationJson("  OWNER@EXAMPLE.TEST  ")))
                .andExpect(status().isConflict());
    }

    @Test
    void invalidEmailIsStillRejectedAfterNormalization() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register").contentType("application/json")
                        .content(registrationJson("  invalid  ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.email").isArray());
        mockMvc.perform(post("/api/v1/auth/login").contentType("application/json")
                        .content(loginJson("  invalid  ")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void existingVerifiedSuperAdminCanLoginAndAccessIdentityWithoutTenant() throws Exception {
        User admin = User.createSuperAdmin("Root", "root@example.test", passwordEncoder.encode(PASSWORD));
        ReflectionTestUtils.setField(admin, "emailVerifiedAt", Instant.now());
        userRepository.saveAndFlush(admin);

        var login = authService.login(new LoginRequest("  ROOT@EXAMPLE.TEST  ", PASSWORD));
        assertThat(login.userId()).isEqualTo(admin.getId());
        assertThat(login.tenantId()).isNull();
        assertThat(login.emailVerified()).isTrue();
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + login.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(admin.getId().toString()));
        mockMvc.perform(get("/api/v1/admin/tenants").header("Authorization", "Bearer " + login.accessToken()))
                .andExpect(status().isOk());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentRegistrationCreatesOneUserAndOneTenant() throws Exception {
        String business = "Concurrent " + UUID.randomUUID();
        String email = UUID.randomUUID() + "@example.test";
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> registerConcurrently(email, business, ready, start));
            var second = executor.submit(() -> registerConcurrently(email.toUpperCase(Locale.ROOT), business, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            assertThat(jdbcTemplate.queryForObject("select count(*) from voice_agent_platform.users where email = ?", Long.class, email)).isEqualTo(1L);
            assertThat(jdbcTemplate.queryForObject("select count(*) from voice_agent_platform.tenants where business_name = ?", Long.class, business)).isEqualTo(1L);
        } finally {
            start.countDown();
            executor.shutdownNow();
            executor.awaitTermination(30, TimeUnit.SECONDS);
            jdbcTemplate.update("delete from voice_agent_platform.users where email = ?", email);
            jdbcTemplate.update("delete from voice_agent_platform.tenants where business_name = ?", business);
        }
    }

    private boolean registerConcurrently(String email, String business, CountDownLatch ready, CountDownLatch start) throws InterruptedException {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent registration did not start");
        }
        try {
            authService.register(new RegisterRequest("Test owner", email, PASSWORD, "+919876543210", business, null));
            return true;
        } catch (EmailAlreadyExistsException exception) {
            return false;
        }
    }

    private static String registrationJson(String email) {
        return """
                {"fullName":"Test owner","email":"%s","password":"%s",
                 "phoneNumber":"+919876543210","businessName":"Test business"}
                """.formatted(email, PASSWORD);
    }

    private static String loginJson(String email) {
        return """
                {"email":"%s","password":"%s"}
                """.formatted(email, PASSWORD);
    }
}
