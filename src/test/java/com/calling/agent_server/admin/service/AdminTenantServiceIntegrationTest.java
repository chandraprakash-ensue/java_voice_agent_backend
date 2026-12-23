package com.calling.agent_server.admin.service;

import com.calling.agent_server.admin.dto.SuperAdminTenantResponse;
import com.calling.agent_server.admin.dto.TenantAdminResponse;
import com.calling.agent_server.admin.dto.TenantBusinessResponse;
import com.calling.agent_server.admin.dto.TenantMemberResponse;
import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.tenant.enums.ReviewStatus;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.user.enums.Role;
import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.query.MutationQuery;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.RecordComponent;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Runs the real secured service against disposable PostgreSQL with transactional fixtures.
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Transactional
@WithMockUser(roles = "SUPER_ADMIN")
class AdminTenantServiceIntegrationTest extends PostgresIntegrationTest {

    private static final Instant BASE_TIME = Instant.parse("2026-06-01T00:00:00Z");

    private final String marker = "it" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

    @Autowired
    private AdminTenantService adminTenantService;

    @Autowired
    private EntityManager entityManager;

    @Test
    @WithMockUser(roles = "TENANT_ADMIN")
    void tenantAdministratorCannotInvokeSecuredServiceDirectly() {
        assertThatThrownBy(() -> adminTenantService.getTenants(0, 20, null, null, null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @WithMockUser(roles = "TENANT_MEMBER")
    void tenantMemberCannotInvokeSecuredServiceDirectly() {
        assertThatThrownBy(() -> adminTenantService.getTenants(0, 20, null, null, null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void unauthenticatedCallerCannotInvokeSecuredServiceDirectly() {
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> adminTenantService.getTenants(0, 20, null, null, null))
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void returnsBusinessAdministratorsAndMembersOfTheCorrectTenant() {
        UUID alpha = insertTenant(marker + " Alpha", TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(2));
        UUID alphaOwner = insertUser(alpha, "Alpha Owner", "owner@" + marker + "-alpha.test", Role.TENANT_ADMIN, hoursAfterBase(2), true, false);
        UUID alphaCoAdmin = insertUser(alpha, "Alpha Co-Admin", "coadmin@" + marker + "-alpha.test", Role.TENANT_ADMIN, hoursAfterBase(3), false, true);
        UUID alphaMember = insertUser(alpha, "Alpha Member", "member@" + marker + "-alpha.test", Role.TENANT_MEMBER, hoursAfterBase(4), false, false);

        UUID beta = insertTenant(marker + " Beta", TenantStatus.PENDING_VERIFICATION, ReviewStatus.PENDING, hoursAfterBase(1));
        UUID betaOwner = insertUser(beta, "Beta Owner", "owner@" + marker + "-beta.test", Role.TENANT_ADMIN, hoursAfterBase(1), false, false);
        UUID betaMember = insertUser(beta, "Beta Member", "member@" + marker + "-beta.test", Role.TENANT_MEMBER, hoursAfterBase(5), false, false);

        insertSuperAdmin("root@" + marker + ".test");

        PageResponse<SuperAdminTenantResponse> page = search(marker);

        assertThat(page.content()).extracting(SuperAdminTenantResponse::tenantId)
                .containsExactly(alpha, beta);

        SuperAdminTenantResponse alphaResponse = page.content().get(0);
        assertThat(alphaResponse.name()).isEqualTo(marker + " Alpha");
        assertThat(alphaResponse.status()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(alphaResponse.reviewStatus()).isEqualTo(ReviewStatus.APPROVED);
        assertThat(alphaResponse.createdAt()).isEqualTo(hoursAfterBase(2));
        assertThat(alphaResponse.updatedAt()).isEqualTo(hoursAfterBase(2));
        assertThat(alphaResponse.business())
                .isEqualTo(new TenantBusinessResponse(marker + " Alpha", "Use case of " + marker + " Alpha"));

        assertThat(alphaResponse.admins()).extracting(TenantAdminResponse::userId)
                .containsExactly(alphaOwner, alphaCoAdmin);
        TenantAdminResponse owner = alphaResponse.admins().get(0);
        assertThat(owner.fullName()).isEqualTo("Alpha Owner");
        assertThat(owner.email()).isEqualTo("owner@" + marker + "-alpha.test");
        assertThat(owner.phoneNumber()).isEqualTo("+919000000000");
        assertThat(owner.role()).isEqualTo(Role.TENANT_ADMIN);
        assertThat(owner.enabled()).isTrue();
        assertThat(owner.emailVerified()).isTrue();
        assertThat(owner.phoneVerified()).isFalse();
        assertThat(owner.createdAt()).isEqualTo(hoursAfterBase(2));
        assertThat(alphaResponse.admins().get(1).phoneVerified()).isTrue();

        assertThat(alphaResponse.members()).extracting(TenantMemberResponse::userId)
                .containsExactly(alphaOwner, alphaCoAdmin, alphaMember);
        assertThat(alphaResponse.memberCount()).isEqualTo(3);

        SuperAdminTenantResponse betaResponse = page.content().get(1);
        assertThat(betaResponse.admins()).extracting(TenantAdminResponse::userId)
                .containsExactly(betaOwner);
        assertThat(betaResponse.members()).extracting(TenantMemberResponse::userId)
                .containsExactly(betaOwner, betaMember);
        assertThat(betaResponse.memberCount()).isEqualTo(2);

        assertThat(page.content())
                .flatExtracting(SuperAdminTenantResponse::members)
                .extracting(TenantMemberResponse::role)
                .doesNotContain(Role.SUPER_ADMIN);
    }

    @Test
    void tenantWithoutUsersHasEmptyCollections() {
        UUID tenant = insertTenant(marker + " Empty", TenantStatus.SUSPENDED, ReviewStatus.REJECTED, hoursAfterBase(0));

        PageResponse<SuperAdminTenantResponse> page = search(marker);

        assertThat(page.content()).hasSize(1);
        SuperAdminTenantResponse response = page.content().get(0);
        assertThat(response.tenantId()).isEqualTo(tenant);
        assertThat(response.admins()).isEmpty();
        assertThat(response.members()).isEmpty();
        assertThat(response.memberCount()).isZero();
    }

    @Test
    void missingBusinessUseCaseIsReturnedAsNull() {
        insertTenant(marker + " No Use Case", null, TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(0));

        SuperAdminTenantResponse response = search(marker).content().get(0);

        assertThat(response.business().businessName()).isEqualTo(marker + " No Use Case");
        assertThat(response.business().businessUseCase()).isNull();
    }

    @Test
    void searchMatchesBusinessNameIgnoringCaseAndSurroundingWhitespace() {
        UUID tenant = insertTenant(marker + " Case Co", TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(0));

        PageResponse<SuperAdminTenantResponse> page =
                search("  " + marker.toUpperCase(Locale.ROOT) + " CASE  ");

        assertThat(page.content()).extracting(SuperAdminTenantResponse::tenantId)
                .containsExactly(tenant);
    }

    @Test
    void searchMatchesTenantAdminEmailButNotMemberEmail() {
        String emailMarker = marker + "mail";

        UUID adminMatch = insertTenant("Admin Email Co " + UUID.randomUUID(), TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(1));
        insertUser(adminMatch, "Owner", "owner." + emailMarker + "@example.test", Role.TENANT_ADMIN, hoursAfterBase(1), false, false);

        UUID memberOnly = insertTenant("Member Email Co " + UUID.randomUUID(), TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(2));
        insertUser(memberOnly, "Member", "member." + emailMarker + "@example.test", Role.TENANT_MEMBER, hoursAfterBase(2), false, false);

        PageResponse<SuperAdminTenantResponse> page = search(emailMarker.toUpperCase(Locale.ROOT));

        assertThat(page.content()).extracting(SuperAdminTenantResponse::tenantId)
                .containsExactly(adminMatch);
    }

    @Test
    void searchTreatsLikeWildcardsLiterally() {
        UUID percent = insertTenant(marker + " 100% Calls", TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(1));
        insertTenant(marker + " 1000 Calls", TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(2));
        UUID underscore = insertTenant(marker + " a_b", TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(3));
        insertTenant(marker + " axb", TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(4));

        assertThat(search(marker + " 100%").content()).extracting(SuperAdminTenantResponse::tenantId)
                .containsExactly(percent);
        assertThat(search(marker + " a_b").content()).extracting(SuperAdminTenantResponse::tenantId)
                .containsExactly(underscore);
    }

    @Test
    void filtersByStatusAndReviewStatus() {
        UUID active = insertTenant(marker + " Active", TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(4));
        UUID suspended = insertTenant(marker + " Suspended", TenantStatus.SUSPENDED, ReviewStatus.APPROVED, hoursAfterBase(3));
        UUID closed = insertTenant(marker + " Closed", TenantStatus.CLOSED, ReviewStatus.REJECTED, hoursAfterBase(2));
        UUID pending = insertTenant(marker + " Pending", TenantStatus.PENDING_VERIFICATION, ReviewStatus.PENDING, hoursAfterBase(1));

        assertThat(tenantIds(search(marker, null, null)))
                .containsExactly(active, suspended, closed, pending);
        assertThat(tenantIds(search(marker, TenantStatus.SUSPENDED, null)))
                .containsExactly(suspended);
        assertThat(tenantIds(search(marker, null, ReviewStatus.APPROVED)))
                .containsExactly(active, suspended);
        assertThat(tenantIds(search(marker, TenantStatus.CLOSED, ReviewStatus.REJECTED)))
                .containsExactly(closed);
        assertThat(tenantIds(search(marker, TenantStatus.CLOSED, ReviewStatus.APPROVED)))
                .isEmpty();
    }

    @Test
    void paginatesInTheDatabaseNewestFirstWithMetadata() {
        UUID[] tenants = new UUID[5];
        for (int i = 0; i < tenants.length; i++) {
            tenants[i] = insertTenant(marker + " Page " + i, TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(i));
        }

        PageResponse<SuperAdminTenantResponse> first =
                adminTenantService.getTenants(0, 2, marker, null, null);
        assertThat(tenantIds(first)).containsExactly(tenants[4], tenants[3]);
        assertThat(first.page()).isZero();
        assertThat(first.size()).isEqualTo(2);
        assertThat(first.totalElements()).isEqualTo(5);
        assertThat(first.totalPages()).isEqualTo(3);
        assertThat(first.first()).isTrue();
        assertThat(first.last()).isFalse();

        PageResponse<SuperAdminTenantResponse> middle =
                adminTenantService.getTenants(1, 2, marker, null, null);
        assertThat(tenantIds(middle)).containsExactly(tenants[2], tenants[1]);
        assertThat(middle.first()).isFalse();
        assertThat(middle.last()).isFalse();

        PageResponse<SuperAdminTenantResponse> last =
                adminTenantService.getTenants(2, 2, marker, null, null);
        assertThat(tenantIds(last)).containsExactly(tenants[0]);
        assertThat(last.last()).isTrue();

        PageResponse<SuperAdminTenantResponse> beyond =
                adminTenantService.getTenants(3, 2, marker, null, null);
        assertThat(beyond.content()).isEmpty();
        assertThat(beyond.totalElements()).isEqualTo(5);
    }

    @Test
    void tenantsCreatedAtTheSameInstantHaveStableOrder() {
        Instant sameTime = hoursAfterBase(0);
        for (int i = 0; i < 4; i++) {
            insertTenant(marker + " Tie " + i, TenantStatus.ACTIVE, ReviewStatus.APPROVED, sameTime);
        }

        List<UUID> pagedOrder = new ArrayList<>();
        pagedOrder.addAll(tenantIds(adminTenantService.getTenants(0, 2, marker, null, null)));
        pagedOrder.addAll(tenantIds(adminTenantService.getTenants(1, 2, marker, null, null)));

        assertThat(pagedOrder)
                .doesNotHaveDuplicates()
                .containsExactlyElementsOf(tenantIds(search(marker)));
    }

    @Test
    void returnsEmptyPageWhenNothingMatches() {
        PageResponse<SuperAdminTenantResponse> page = search(marker + "-nothing-matches");

        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isZero();
        assertThat(page.totalPages()).isZero();
        assertThat(page.first()).isTrue();
        assertThat(page.last()).isTrue();
    }

    @Test
    void loadsAPageWithAConstantNumberOfQueries() {
        for (int i = 0; i < 4; i++) {
            UUID tenant = insertTenant(marker + " Bulk " + i, TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(i));
            insertUser(tenant, "Owner " + i, "owner" + i + "@" + marker + ".test", Role.TENANT_ADMIN, hoursAfterBase(i), false, false);
            insertUser(tenant, "Member " + i, "member" + i + "@" + marker + ".test", Role.TENANT_MEMBER, hoursAfterBase(i), false, false);
        }
        entityManager.clear();

        Statistics statistics = entityManager.getEntityManagerFactory()
                .unwrap(SessionFactory.class)
                .getStatistics();
        statistics.clear();

        PageResponse<SuperAdminTenantResponse> page =
                adminTenantService.getTenants(0, 3, marker, null, null);

        assertThat(page.content()).hasSize(3);
        assertThat(page.content()).allSatisfy(tenant -> assertThat(tenant.memberCount()).isEqualTo(2));
        // tenant page + total count + one bulk user query, independent of page size
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(3);
    }

    @Test
    void responseNeverContainsCredentials() {
        UUID tenant = insertTenant(marker + " Secure", TenantStatus.ACTIVE, ReviewStatus.APPROVED, hoursAfterBase(0));
        insertUser(tenant, "Owner", "owner@" + marker + ".test", Role.TENANT_ADMIN, hoursAfterBase(0), true, true);

        String json = JsonMapper.builder().build().writeValueAsString(search(marker));

        assertThat(json)
                .contains("owner@" + marker + ".test")
                .doesNotContain(passwordHashFor("owner@" + marker + ".test"))
                .doesNotContainIgnoringCase("password");

        for (Class<?> dto : List.of(
                SuperAdminTenantResponse.class,
                TenantBusinessResponse.class,
                TenantAdminResponse.class,
                TenantMemberResponse.class,
                PageResponse.class
        )) {
            assertThat(Arrays.stream(dto.getRecordComponents()).map(RecordComponent::getName))
                    .noneMatch(name -> name.matches("(?i).*(password|hash|otp|token|secret|apikey).*"));
        }
    }

    private PageResponse<SuperAdminTenantResponse> search(String search) {
        return search(search, null, null);
    }

    private PageResponse<SuperAdminTenantResponse> search(
            String search,
            TenantStatus status,
            ReviewStatus reviewStatus
    ) {
        return adminTenantService.getTenants(0, 20, search, status, reviewStatus);
    }

    private static List<UUID> tenantIds(PageResponse<SuperAdminTenantResponse> page) {
        return page.content().stream().map(SuperAdminTenantResponse::tenantId).toList();
    }

    private static Instant hoursAfterBase(int hours) {
        return BASE_TIME.plus(Duration.ofHours(hours));
    }

    private static String passwordHashFor(String email) {
        return "$argon2id$test-only-hash-for-" + email;
    }

    private UUID insertTenant(String name, TenantStatus status, ReviewStatus reviewStatus, Instant createdAt) {
        return insertTenant(name, "Use case of " + name, status, reviewStatus, createdAt);
    }

    private UUID insertTenant(
            String name,
            String useCase,
            TenantStatus status,
            ReviewStatus reviewStatus,
            Instant createdAt
    ) {
        UUID id = UUID.randomUUID();
        nativeMutation("""
                        insert into voice_agent_platform.tenants
                            (id, business_name, business_use_case, status, review_status, created_at, updated_at)
                        values (?1, ?2, ?3, ?4, ?5, ?6, ?7)
                        """)
                .setParameter(1, id)
                .setParameter(2, name)
                .setParameter(3, useCase, String.class)
                .setParameter(4, status.name())
                .setParameter(5, reviewStatus.name())
                .setParameter(6, createdAt)
                .setParameter(7, createdAt)
                .executeUpdate();
        return id;
    }

    private UUID insertUser(
            UUID tenantId,
            String fullName,
            String email,
            Role role,
            Instant createdAt,
            boolean emailVerified,
            boolean phoneVerified
    ) {
        UUID id = UUID.randomUUID();
        nativeMutation("""
                        insert into voice_agent_platform.users
                            (id, tenant_id, full_name, email, password_hash, phone_number, role,
                             email_verified_at, phone_verified_at, enabled, created_at, updated_at)
                        values (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, true, ?10, ?11)
                        """)
                .setParameter(1, id)
                .setParameter(2, tenantId)
                .setParameter(3, fullName)
                .setParameter(4, email)
                .setParameter(5, passwordHashFor(email))
                .setParameter(6, "+919000000000")
                .setParameter(7, role.name())
                .setParameter(8, emailVerified ? createdAt : null, Instant.class)
                .setParameter(9, phoneVerified ? createdAt : null, Instant.class)
                .setParameter(10, createdAt)
                .setParameter(11, createdAt)
                .executeUpdate();
        return id;
    }

    private MutationQuery nativeMutation(String sql) {
        return entityManager.unwrap(Session.class).createNativeMutationQuery(sql);
    }

    private void insertSuperAdmin(String email) {
        nativeMutation("""
                        insert into voice_agent_platform.users
                            (id, tenant_id, full_name, email, password_hash, role)
                        values (?1, null, 'Root', ?2, ?3, 'SUPER_ADMIN')
                        """)
                .setParameter(1, UUID.randomUUID())
                .setParameter(2, email)
                .setParameter(3, passwordHashFor(email))
                .executeUpdate();
    }
}
