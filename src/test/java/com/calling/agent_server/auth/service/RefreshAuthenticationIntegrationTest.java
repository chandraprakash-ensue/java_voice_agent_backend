package com.calling.agent_server.auth.service;

import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import com.calling.agent_server.auth.repository.AuthSessionRepository;
import com.calling.agent_server.auth.repository.RefreshTokenRepository;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import jakarta.persistence.EntityManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class RefreshAuthenticationIntegrationTest extends PostgresIntegrationTest {
    private static final String AUTH = "/api/v1/auth";
    private static final String CSRF = "X-CSRF-Protection";
    private static final String COOKIE = "refresh_token";
    private static final String PASSWORD = "TestPassword123!";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String email = UUID.randomUUID() + "@example.test";
    private UUID userId;
    private UUID tenantId;

    @Autowired private MockMvc mvc;
    @Autowired private AuthSessionRepository sessions;
    @Autowired private RefreshTokenRepository tokens;
    @Autowired private TenantRepository tenants;
    @Autowired private EntityManager entityManager;
    @Autowired private TransactionTemplate transaction;
    @Autowired private JwtDecoder jwtDecoder;
    @Autowired private AuthService auth;
    @Autowired private UserRepository users;
    @Autowired private PasswordEncoder passwords;

    @AfterEach
    void cleanFixture() {
        if (userId != null) {
            users.deleteById(userId);
        }
        if (tenantId != null) {
            tenants.deleteById(tenantId);
        }
    }

    @Test
    void loginStoresOnlyHashAndRotatesWithSameSessionExpiry() throws Exception {
        createTenantAdmin();
        MvcResult signedIn = login();
        String raw = cookie(signedIn);
        assertThat(raw.length()).isEqualTo(43);
        String header = signedIn.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(header.substring(header.indexOf(';'))).contains("Path=/api/v1/auth", "HttpOnly", "Secure",
                "SameSite=Lax", "Max-Age=604800");
        assertThat(signedIn.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(signedIn.getResponse().getContentAsString().contains(raw)).isFalse();
        var jwt = jwtDecoder.decode(access(signedIn));
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(15));
        String hash = hash(raw);
        UUID session = tokens.findSessionIdByHash(hash).orElseThrow();
        ageSession(session, 1);
        MvcResult rotated = mvc.perform(sessionPost("/refresh", raw)).andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresIn").value(900)).andReturn();
        String replacement = cookie(rotated);
        assertThat(replacement.equals(raw)).isFalse();
        assertThat(access(rotated).equals(access(signedIn))).isFalse();
        assertThat(tokens.findByTokenHash(hash).orElseThrow().isUsed()).isTrue();
        assertThat(tokens.findSessionIdByHash(hash(replacement))).contains(session);
        String rotationHeader = rotated.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        long age = Long.parseLong(rotationHeader.split("Max-Age=")[1].split(";")[0]);
        assertThat(age).isBetween(518350L, 518400L);
    }

    @Test
    void reuseRevocationCommitsAndDoesNotAffectAnotherSession() throws Exception {
        createTenantAdmin();
        String initial = cookie(login());
        String separate = cookie(login());
        String rotated = cookie(mvc.perform(sessionPost("/refresh", initial)).andExpect(status().isOk()).andReturn());

        mvc.perform(sessionPost("/refresh", initial)).andExpect(status().isUnauthorized());
        assertThat(revoked(initial)).isTrue();
        mvc.perform(sessionPost("/refresh", rotated)).andExpect(status().isUnauthorized());
        mvc.perform(sessionPost("/refresh", separate)).andExpect(status().isOk());
    }

    @Test
    void concurrentRefreshSerializesRotationAndRevokesSessionOnReuse() throws Exception {
        createTenantAdmin();
        String raw = cookie(login());
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var request = (java.util.concurrent.Callable<MvcResult>) () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Concurrent refresh did not start");
                }
                return mvc.perform(sessionPost("/refresh", raw)).andReturn();
            };
            var first = pool.submit(request);
            var second = pool.submit(request);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            MvcResult result1 = first.get(30, TimeUnit.SECONDS);
            MvcResult result2 = second.get(30, TimeUnit.SECONDS);
            assertThat(List.of(result1.getResponse().getStatus(), result2.getResponse().getStatus()))
                    .containsExactlyInAnyOrder(200, 401);
            MvcResult success = result1.getResponse().getStatus() == 200 ? result1 : result2;
            assertThat(revoked(raw)).isTrue();
            mvc.perform(sessionPost("/refresh", cookie(success))).andExpect(status().isUnauthorized());
        } finally {
            start.countDown();
            pool.shutdownNow();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void expiredUnknownAndMissingTokensReturnUnauthorized() throws Exception {
        createTenantAdmin();
        String raw = cookie(login());
        ageSession(tokens.findSessionIdByHash(hash(raw)).orElseThrow(), 8);
        mvc.perform(sessionPost("/refresh", raw)).andExpect(status().isUnauthorized());
        mvc.perform(sessionPost("/refresh", "x".repeat(43))).andExpect(status().isUnauthorized());
        mvc.perform(sessionPost("/refresh", null)).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutClearsCookieAndIsIdempotent() throws Exception {
        createTenantAdmin();
        String raw = cookie(login());
        for (String token : new String[]{raw, raw, null}) {
            mvc.perform(sessionPost("/logout", token)).andExpect(status().isNoContent())
                    .andExpect(header().string(HttpHeaders.SET_COOKIE,
                            org.hamcrest.Matchers.allOf(org.hamcrest.Matchers.containsString("refresh_token=;"),
                                    org.hamcrest.Matchers.containsString("Max-Age=0"))));
        }
        assertThat(revoked(raw)).isTrue();
        mvc.perform(sessionPost("/refresh", raw)).andExpect(status().isUnauthorized());
    }

    @Test
    void refreshRevalidatesUserAndTenant() throws Exception {
        createTenantAdmin();
        String disabled = cookie(login());
        setEnabled(false);
        mvc.perform(sessionPost("/refresh", disabled)).andExpect(status().isUnauthorized());
        assertThat(revoked(disabled)).isTrue();
        setEnabled(true);

        String suspended = cookie(login());
        transaction.executeWithoutResult(status -> entityManager.createQuery(
                "update Tenant t set t.status = :status where t.id = :id")
                .setParameter("status", TenantStatus.SUSPENDED).setParameter("id", tenantId).executeUpdate());
        mvc.perform(sessionPost("/refresh", suspended)).andExpect(status().isUnauthorized());
        assertThat(revoked(suspended)).isTrue();
    }

    @Test
    void superAdminRefreshesWithoutTenant() throws Exception {
        User root = users.saveAndFlush(User.createSuperAdmin("Root", email, passwords.encode(PASSWORD)));
        userId = root.getId();
        mvc.perform(sessionPost("/refresh", cookie(login()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("SUPER_ADMIN"))
                .andExpect(jsonPath("$.tenantId").isEmpty());
    }

    @Test
    void browserSessionEndpointsRequireCsrfHeaderAndTrustedOrigins() throws Exception {
        createTenantAdmin();
        String raw = cookie(login());
        for (String path : List.of("/refresh", "/logout")) {
            mvc.perform(post(AUTH + path).cookie(new Cookie(COOKIE, raw))).andExpect(status().isForbidden());
            mvc.perform(sessionPost(path, raw).header(HttpHeaders.ORIGIN, "https://foreign.example"))
                    .andExpect(status().isForbidden());
            mvc.perform(options(AUTH + path).header(HttpHeaders.ORIGIN, "http://localhost:5173")
                            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, CSRF))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
                    .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"));
        }
        mvc.perform(post(AUTH + "/login").header(HttpHeaders.ORIGIN, "https://foreign.example")
                        .contentType("application/json").content(loginBody())).andExpect(status().isForbidden());
        mvc.perform(sessionPost("/refresh", raw).header(HttpHeaders.ORIGIN, "http://localhost:5173"))
                .andExpect(status().isOk());
    }

    private void createTenantAdmin() {
        var registered = auth.register(new com.calling.agent_server.auth.dto.RegisterRequest(
                "Test owner", email, PASSWORD, "+919876543210", "Session test", null));
        userId = registered.userId();
        tenantId = registered.tenantId();
    }

    private void ageSession(UUID id, int days) {
        var expires = sessions.findById(id).orElseThrow().getExpiresAt().minus(Duration.ofDays(days));
        transaction.executeWithoutResult(status -> entityManager.createQuery("""
                update AuthSession s set s.createdAt = :created, s.expiresAt = :expires where s.id = :id
                """).setParameter("created", expires.minus(Duration.ofDays(7)))
                .setParameter("expires", expires).setParameter("id", id).executeUpdate());
    }

    private void setEnabled(boolean enabled) {
        transaction.executeWithoutResult(status -> entityManager.createQuery(
                "update User u set u.enabled = :enabled where u.id = :id")
                .setParameter("enabled", enabled).setParameter("id", userId).executeUpdate());
    }

    private boolean revoked(String raw) throws Exception {
        UUID session = tokens.findSessionIdByHash(hash(raw)).orElseThrow();
        return !sessions.findById(session).orElseThrow().isActiveAt(java.time.Instant.now());
    }

    private MvcResult login() throws Exception {
        return mvc.perform(post(AUTH + "/login").contentType("application/json").content(loginBody()))
                .andExpect(status().isOk()).andReturn();
    }

    private String loginBody() {
        return """
                {"email":"%s","password":"%s"}
                """.formatted(email, PASSWORD);
    }

    private MockHttpServletRequestBuilder sessionPost(String path, String token) {
        var request = post(AUTH + path).header(CSRF, "1");
        return token == null ? request : request.cookie(new Cookie(COOKIE, token));
    }

    private String cookie(MvcResult response) {
        String header = response.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        return header.substring(COOKIE.length() + 1, header.indexOf(';'));
    }

    private String access(MvcResult response) throws Exception {
        return JSON.readTree(response.getResponse().getContentAsString()).get("accessToken").asString();
    }

    private String hash(String token) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
    }
}
