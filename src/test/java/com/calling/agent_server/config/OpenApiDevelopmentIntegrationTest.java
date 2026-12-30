package com.calling.agent_server.config;

import com.calling.agent_server.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class OpenApiDevelopmentIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void documentsAllApplicationApisWithTheirSchemasAndSecurity() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.type").value("http"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.bearerFormat").value("JWT"))
                .andExpect(jsonPath("$.components.securitySchemes.workerAuth.type").value("http"))
                .andExpect(jsonPath("$.components.securitySchemes.workerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.requestBody.content['application/json'].schema['$ref']")
                        .value("#/components/schemas/RegisterRequest"))
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.responses['201'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/RegisterResponse"))
                .andExpect(jsonPath("$.paths['/api/v1/auth/register'].post.responses['409']").exists())


                .andExpect(
                        jsonPath("$.paths['/api/v1/agents'].post").exists()
                )
                .andExpect(
                        jsonPath("$.paths['/api/v1/agents'].get").exists()
                )
                .andExpect(
                        jsonPath(
                                "$.paths['/api/v1/admin/tenants/{tenantId}/agents'].get"
                        ).exists()
                )
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.responses['200'].headers['Set-Cookie']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/refresh'].post.responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/LoginResponse"))
                .andExpect(jsonPath("$.paths['/api/v1/auth/refresh'].post.responses['401']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/logout'].post.responses['204']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/LoginResponse"))
                .andExpect(jsonPath("$.paths['/api/v1/auth/me'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/auth/me'].get.parameters").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants'].get.parameters[*].name",
                        containsInAnyOrder("page", "size", "search", "status", "reviewStatus")))
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants'].get.responses['200'].content['application/json'].schema['$ref']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants/{tenantId}/review-status'].patch.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants/{tenantId}/review-status'].patch.responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/TenantReviewStatusResponse"))
                .andExpect(jsonPath("$.components.schemas.UpdateTenantReviewStatusRequest.properties.reviewStatus.enum",
                        containsInAnyOrder("APPROVED", "REJECTED")))
                .andExpect(jsonPath("$.paths['/api/v1/agents/{agentId}'].put.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/agents/{agentId}'].put.responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/AgentResponse"))
                .andExpect(jsonPath("$.paths['/api/v1/agents/{agentId}'].delete.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/agents/{agentId}'].delete.responses['204'].content").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/agents/{agentId}/status'].patch.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/agents/{agentId}/status'].patch.requestBody.content['application/json'].schema['$ref']")
                        .value("#/components/schemas/UpdateAgentStatusRequest"))
                .andExpect(jsonPath("$.paths['/api/v1/agents/{agentId}/status'].patch.responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/AgentResponse"))
                .andExpect(jsonPath("$.paths['/api/v1/agents/{agentId}/status'].patch.responses['409']").exists())
                .andExpect(jsonPath("$.components.schemas.UpdateAgentStatusRequest.properties.status.enum",
                        containsInAnyOrder("DRAFT", "PUBLISHED", "ARCHIVED")))
                .andExpect(jsonPath("$.components.schemas.AgentResponse.properties.status.enum",
                        containsInAnyOrder("DRAFT", "PUBLISHED", "ARCHIVED")))
                .andExpect(jsonPath("$.paths['/api/v1/internal/calls'].post.security[0].workerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/internal/calls'].post.responses['201'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/InternalCallIdentityResponse"))
                .andExpect(jsonPath("$.paths['/api/v1/internal/calls/by-sid/{callSid}'].get.security[0].workerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/internal/calls/by-sid/{callSid}'].get.responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/InternalCallIdentityResponse"))
                .andExpect(jsonPath("$.paths['/api/v1/internal/calls/{callId}'].patch.security[0].workerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/internal/calls/{callId}/turns/{turnIndex}'].put.security[0].workerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/internal/calls/{callId}/transcript-lines/{seq}'].put.security[0].workerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/internal/calls/{callId}/recordings/{recordingSid}'].put.security[0].workerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/calls'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/calls'].post.responses['402']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/wallet'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/admin/plans'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/admin/plans'].post.responses['201']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/plans/{planId}'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/plans/{planId}'].patch.responses['409']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/plans'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/plans/{planId}'].get").exists())
                .andExpect(jsonPath("$.components.schemas.PlanResponse.properties.createdBy").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.AdminPlanResponse.properties.updatedBy").exists())
                .andExpect(jsonPath("$.paths['/api/v1/wallet/transactions'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/wallet/settings'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/admin/wallet/settings'].put").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants/{tenantId}/wallet'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants/{tenantId}/wallet/transactions'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants/{tenantId}/wallet/pricing'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants/{tenantId}/wallet/pricing'].put").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants/{tenantId}/wallet/pricing'].delete").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants/{tenantId}/wallet/credits'].post.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/admin/tenants/{tenantId}/calls/summary'].get").exists())
                .andExpect(jsonPath("$.components.schemas.SuperAdminTenantResponse.properties.members").exists())
                .andExpect(jsonPath("$.components.schemas.RegisterRequest.properties.password.minLength").value(8));
    }

    @Test
    void swaggerUiIsAccessibleButApiAuthorizationStillApplies() throws Exception {
        mockMvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        mockMvc.perform(get("/swagger-ui/swagger-ui-bundle.js")).andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs.yaml")).andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/internal/calls/by-sid/CA00000000000000000000000000000000"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/tenants")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/tenants").with(jwt()
                        .authorities(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN"))))
                .andExpect(status().isForbidden());
    }
}
