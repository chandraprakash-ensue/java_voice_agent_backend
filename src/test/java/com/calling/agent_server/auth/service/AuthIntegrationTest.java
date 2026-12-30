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
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.repository.TenantRepository;
import org.springframework.data.domain.Example;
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
    private TenantRepository tenants;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private VerificationDelivery delivery;

    @Test
    void bothContactsUnlockReviewAndApprovalFundsTheFreePlanOnce() throws Exception {
        String email = "onboarding@example.test";
        var registered = authService.register(new RegisterRequest("Owner", email, PASSWORD, "+12025550101", "New", null));
        String token = "Bearer " + authService.login(new LoginRequest(email, PASSWORD)).accessToken();
        String admin = "Bearer " + newAdminToken();
        String review = "/api/v1/admin/tenants/" + registered.tenantId() + "/review-status";
        var approval = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(review)
                .header("Authorization", admin).contentType("application/json").content("{\"reviewStatus\":\"APPROVED\"}");
        mockMvc.perform(approval).andExpect(status().isConflict());
        mockMvc.perform(get("/api/v1/wallet").header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.planName").value("Free")).andExpect(jsonPath("$.agentLimit").value(1))
                .andExpect(jsonPath("$.balanceMinor").value(0)).andExpect(jsonPath("$.maxCallCostMinor").value(125));
        String base = "/api/v1/auth/verification/";
        mockMvc.perform(post(base + "EMAIL/send").header("Authorization", token)).andExpect(status().isOk());
        mockMvc.perform(post(base + "EMAIL/send").header("Authorization", token)).andExpect(status().isTooManyRequests());
        var code = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(delivery).email(org.mockito.ArgumentMatchers.eq(email), code.capture());
        String otherEmail = "second-onboarding@example.test";
        authService.register(new RegisterRequest("Other", otherEmail, PASSWORD, "+12025550102", "Other", null));
        String otherToken = "Bearer " + authService.login(new LoginRequest(otherEmail, PASSWORD)).accessToken();
        mockMvc.perform(post(base + "EMAIL/confirm").header("Authorization", otherToken).contentType("application/json")
                .content("{\"code\":\"" + code.getValue() + "\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.emailVerified").value(false));
        String wrong = code.getValue().equals("000000") ? "000001" : "000000";
        mockMvc.perform(post(base + "EMAIL/confirm").header("Authorization", token).contentType("application/json")
                .content("{\"code\":\"" + wrong + "\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.emailVerified").value(false))
                .andExpect(jsonPath("$.reviewStatus").value("NOT_SUBMITTED"));
        mockMvc.perform(post(base + "EMAIL/confirm").header("Authorization", token).contentType("application/json")
                .content("{\"code\":\"" + code.getValue() + "\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("NOT_SUBMITTED"));
        mockMvc.perform(approval).andExpect(status().isConflict());
        org.mockito.Mockito.when(delivery.sms("+12025550101")).thenReturn("VE" + "1".repeat(32));
        org.mockito.Mockito.when(delivery.checkSms("VE" + "1".repeat(32), "123456")).thenReturn(true);
        mockMvc.perform(post(base + "PHONE/send").header("Authorization", token)).andExpect(status().isOk());
        mockMvc.perform(post(base + "PHONE/confirm").header("Authorization", token).contentType("application/json")
                .content("{\"code\":\"999999\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.phoneVerified").value(false))
                .andExpect(jsonPath("$.reviewStatus").value("NOT_SUBMITTED"));
        mockMvc.perform(post(base + "PHONE/confirm").header("Authorization", token).contentType("application/json")
                .content("{\"code\":\"123456\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewStatus").value("PENDING"));
        mockMvc.perform(approval).andExpect(status().isOk());
        mockMvc.perform(approval).andExpect(status().isOk());
        assertThat(authService.login(new LoginRequest(email, PASSWORD)).reviewStatus().name()).isEqualTo("APPROVED");
        mockMvc.perform(get("/api/v1/wallet").header("Authorization", otherToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceMinor").value(0))
                .andExpect(jsonPath("$.reviewStatus").value("NOT_SUBMITTED"));
        mockMvc.perform(get("/api/v1/wallet").header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceMinor").value(1000));
        mockMvc.perform(get("/api/v1/wallet/transactions").header("Authorization", token))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    private String newAdminToken() {
        String email = UUID.randomUUID() + "@example.test";
        userRepository.saveAndFlush(User.createSuperAdmin("Root", email, passwordEncoder.encode(PASSWORD)));
        return authService.login(new LoginRequest(email, PASSWORD)).accessToken();
    }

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

        var registered = userRepository.findByEmailIgnoreCase(expected).orElseThrow();
        assertThat(registered.getEmail()).isEqualTo(expected);
        var tenantId = registered.getTenant().getId();
        var tenant = tenants.findById(tenantId).orElseThrow();
        assertThat(tenant.getPlanId()).isNotNull();
        assertThat(tenant.getTrialStatus().name()).isEqualTo("PENDING");
        assertThat(tenant.getReviewStatus().name()).isEqualTo("NOT_SUBMITTED");

        mockMvc.perform(post("/api/v1/auth/login").contentType("application/json")
                        .content(loginJson("  " + expected.toUpperCase(Locale.ROOT) + "  ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("TENANT_ADMIN"))
                .andExpect(jsonPath("$.tenantId").isNotEmpty())
                .andExpect(jsonPath("$.emailVerified").value(false));
        assertThat(tenants.findById(tenantId).orElseThrow().getPlanId()).isEqualTo(tenant.getPlanId());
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
            assertThat(userRepository.findByEmailIgnoreCase(email)).isPresent();
            assertThat(tenants.count(Example.of(new Tenant(business, null)))).isEqualTo(1L);
        } finally {
            start.countDown();
            executor.shutdownNow();
            executor.awaitTermination(30, TimeUnit.SECONDS);
            userRepository.findByEmailIgnoreCase(email).ifPresent(userRepository::delete);
            tenants.findAll(Example.of(new Tenant(business, null))).forEach(tenants::delete);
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
