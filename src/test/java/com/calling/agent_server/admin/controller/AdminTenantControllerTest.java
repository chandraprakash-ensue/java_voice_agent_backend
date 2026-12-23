package com.calling.agent_server.admin.controller;

import com.calling.agent_server.admin.dto.SuperAdminTenantResponse;
import com.calling.agent_server.admin.dto.TenantAdminResponse;
import com.calling.agent_server.admin.dto.TenantBusinessResponse;
import com.calling.agent_server.admin.dto.TenantMemberResponse;
import com.calling.agent_server.admin.service.AdminTenantService;
import com.calling.agent_server.agent.service.AgentService;
import com.calling.agent_server.auth.service.JwtService;
import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.config.JwtConfig;
import com.calling.agent_server.config.SecurityConfig;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.enums.ReviewStatus;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.enums.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsStringIgnoringCase;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AdminTenantController.class)
@Import({SecurityConfig.class, JwtConfig.class, JwtService.class})
@TestPropertySource(properties =
        "app.jwt.secret=YWdlbnQtc2VydmVyLXRlc3Qtb25seS1qd3Qtc2VjcmV0LWtleS0wMTIzNDU2Nzg5")
class AdminTenantControllerTest {

    private static final String ENDPOINT = "/api/v1/admin/tenants";

    private static final Instant CREATED_AT = Instant.parse("2026-12-01T10:15:30Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private AdminTenantService adminTenantService;

    @MockitoBean
    private AgentService agentService;

    @Test
    void superAdminWithoutTenantRetrievesTenants() throws Exception {
        String token = jwtService.generateToken(superAdmin());
        assertThat(jwtDecoder.decode(token).getClaims()).doesNotContainKey("tenant_id");

        SuperAdminTenantResponse tenant = sampleTenant();
        when(adminTenantService.getTenants(0, 20, null, null, null))
                .thenReturn(new PageResponse<>(List.of(tenant), 0, 20, 1, 1, true, true));

        mockMvc.perform(get(ENDPOINT).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].tenantId").value(tenant.tenantId().toString()))
                .andExpect(jsonPath("$.content[0].name").value("Acme Corp"))
                .andExpect(jsonPath("$.content[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.content[0].reviewStatus").value("APPROVED"))
                .andExpect(jsonPath("$.content[0].createdAt").value("2026-12-01T10:15:30Z"))
                .andExpect(jsonPath("$.content[0].business.businessName").value("Acme Corp"))
                .andExpect(jsonPath("$.content[0].business.businessUseCase").value("Appointment reminders"))
                .andExpect(jsonPath("$.content[0].admins", hasSize(1)))
                .andExpect(jsonPath("$.content[0].admins[0].email").value("jane@acme.test"))
                .andExpect(jsonPath("$.content[0].admins[0].phoneNumber").value("+919876543210"))
                .andExpect(jsonPath("$.content[0].admins[0].role").value("TENANT_ADMIN"))
                .andExpect(jsonPath("$.content[0].admins[0].enabled").value(true))
                .andExpect(jsonPath("$.content[0].admins[0].emailVerified").value(true))
                .andExpect(jsonPath("$.content[0].admins[0].phoneVerified").value(false))
                .andExpect(jsonPath("$.content[0].members", hasSize(2)))
                .andExpect(jsonPath("$.content[0].members[1].role").value("TENANT_MEMBER"))
                .andExpect(jsonPath("$.content[0].memberCount").value(2))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.first").value(true))
                .andExpect(jsonPath("$.last").value(true));
    }

    @Test
    void forwardsPaginationAndFiltersAndReturnsPageMetadata() throws Exception {
        when(adminTenantService.getTenants(2, 5, "acme", TenantStatus.SUSPENDED, ReviewStatus.REJECTED))
                .thenReturn(new PageResponse<>(List.of(sampleTenant()), 2, 5, 11, 3, false, true));

        mockMvc.perform(get(ENDPOINT)
                        .header("Authorization", superAdminBearer())
                        .param("page", "2")
                        .param("size", "5")
                        .param("search", "acme")
                        .param("status", "SUSPENDED")
                        .param("reviewStatus", "REJECTED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(5))
                .andExpect(jsonPath("$.totalElements").value(11))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.first").value(false))
                .andExpect(jsonPath("$.last").value(true));

        verify(adminTenantService)
                .getTenants(2, 5, "acme", TenantStatus.SUSPENDED, ReviewStatus.REJECTED);
    }

    @Test
    void emptyTenantCollectionReturnsOk() throws Exception {
        when(adminTenantService.getTenants(0, 20, null, null, null))
                .thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0, true, true));

        mockMvc.perform(get(ENDPOINT).header("Authorization", superAdminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(0)))
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0));
    }

    @Test
    void tenantAdminIsForbidden() throws Exception {
        String token = jwtService.generateToken(tenantUser(Role.TENANT_ADMIN));

        mockMvc.perform(get(ENDPOINT).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        verifyNoInteractions(adminTenantService);
    }

    @Test
    void tenantMemberIsForbidden() throws Exception {
        String token = jwtService.generateToken(tenantUser(Role.TENANT_MEMBER));

        mockMvc.perform(get(ENDPOINT).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        verifyNoInteractions(adminTenantService);
    }

    @Test
    void unauthenticatedRequestIsUnauthorized() throws Exception {
        mockMvc.perform(get(ENDPOINT))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(adminTenantService);
    }

    @Test
    void invalidTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get(ENDPOINT).header("Authorization", "Bearer not-a-valid-token"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(adminTenantService);
    }

    @ParameterizedTest
    @CsvSource({
            "page, -1",
            "page, abc",
            "size, 0",
            "size, 101",
            "status, PENDING",
            "reviewStatus, UNKNOWN"
    })
    void invalidQueryParameterReturnsBadRequest(String name, String value) throws Exception {
        mockMvc.perform(get(ENDPOINT)
                        .header("Authorization", superAdminBearer())
                        .param(name, value))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Request validation failed"))
                .andExpect(jsonPath("$.errors." + name).isArray());

        verifyNoInteractions(adminTenantService);
    }

    @Test
    void tooLongSearchReturnsBadRequest() throws Exception {
        mockMvc.perform(get(ENDPOINT)
                        .header("Authorization", superAdminBearer())
                        .param("search", "a".repeat(255)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.search").isArray());

        verifyNoInteractions(adminTenantService);
    }

    @Test
    void invalidParametersFromUnauthenticatedCallerAreUnauthorized() throws Exception {
        mockMvc.perform(get(ENDPOINT).param("size", "1000"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void responseDoesNotExposeCredentialFields() throws Exception {
        when(adminTenantService.getTenants(0, 20, null, null, null))
                .thenReturn(new PageResponse<>(List.of(sampleTenant()), 0, 20, 1, 1, true, true));

        mockMvc.perform(get(ENDPOINT).header("Authorization", superAdminBearer()))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsStringIgnoringCase("password"))))
                .andExpect(content().string(not(containsStringIgnoringCase("hash"))))
                .andExpect(content().string(not(containsStringIgnoringCase("token"))))
                .andExpect(content().string(not(containsStringIgnoringCase("otp"))));
    }

    private String superAdminBearer() {
        return "Bearer " + jwtService.generateToken(superAdmin());
    }

    private static User superAdmin() {
        User user = User.createSuperAdmin("Platform Administrator", "root@platform.test", "unused-hash");
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }

    private static User tenantUser(Role role) {
        Tenant tenant = new Tenant("Acme Corp", null);
        ReflectionTestUtils.setField(tenant, "id", UUID.randomUUID());

        User user = new User(tenant, "Jane Doe", "jane@acme.test", "unused-hash", "+919876543210");
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(user, "role", role);
        return user;
    }

    private static SuperAdminTenantResponse sampleTenant() {
        UUID adminId = UUID.randomUUID();

        return new SuperAdminTenantResponse(
                UUID.randomUUID(),
                "Acme Corp",
                TenantStatus.ACTIVE,
                ReviewStatus.APPROVED,
                CREATED_AT,
                CREATED_AT,
                new TenantBusinessResponse("Acme Corp", "Appointment reminders"),
                List.of(new TenantAdminResponse(
                        adminId, "Jane Admin", "jane@acme.test", "+919876543210",
                        Role.TENANT_ADMIN, true, true, false, CREATED_AT
                )),
                List.of(
                        new TenantMemberResponse(
                                adminId, "Jane Admin", "jane@acme.test",
                                Role.TENANT_ADMIN, true, CREATED_AT
                        ),
                        new TenantMemberResponse(
                                UUID.randomUUID(), "Bob Member", "bob@acme.test",
                                Role.TENANT_MEMBER, true, CREATED_AT
                        )
                ),
                2
        );
    }
}
