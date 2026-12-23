package com.calling.agent_server.user.repository;

import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class UserRepositoryIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private UserRepository userRepository;

    private Tenant firstTenant;
    private Tenant secondTenant;
    private User firstUser;
    private User secondUser;
    private User superAdmin;

    @BeforeEach
    void createUsers() {
        firstTenant = tenantRepository.save(new Tenant("First business", null));
        secondTenant = tenantRepository.save(new Tenant("Second business", null));
        firstUser = saveTenantUser(firstTenant);
        secondUser = saveTenantUser(secondTenant);
        superAdmin = userRepository.saveAndFlush(User.createSuperAdmin("Root", randomEmail(), "unused"));
    }

    @Test
    void returnsUsersOnlyForTheRequestedTenant() {
        assertThat(userRepository.findByIdAndTenant_Id(firstUser.getId(), firstTenant.getId()))
                .contains(firstUser);
        assertThat(userRepository.findByIdAndTenant_Id(secondUser.getId(), firstTenant.getId())).isEmpty();
        assertThat(userRepository.findAllUserByTenant_Id(firstTenant.getId())).containsExactly(firstUser);
    }

    @Test
    void missingUserOrTenantIdReturnsNoResults() {
        assertThat(userRepository.findByIdAndTenant_Id(UUID.randomUUID(), firstTenant.getId())).isEmpty();
        assertThat(userRepository.findByIdAndTenant_Id(firstUser.getId(), UUID.randomUUID())).isEmpty();
        assertThat(userRepository.findByIdAndTenant_Id(null, firstTenant.getId())).isEmpty();
        assertThat(userRepository.findByIdAndTenant_Id(firstUser.getId(), null)).isEmpty();
        assertThat(userRepository.findAllUserByTenant_Id(null)).isEmpty();
        assertThat(userRepository.findAllUserByTenant_Id(UUID.randomUUID())).isEmpty();
    }

    @Test
    void tenantScopedQueriesNeverReturnTenantlessSuperAdmins() {
        assertThat(userRepository.findByIdAndTenant_Id(superAdmin.getId(), null)).isEmpty();
        assertThat(userRepository.findByIdAndTenant_Id(superAdmin.getId(), firstTenant.getId())).isEmpty();
        assertThat(userRepository.findById(superAdmin.getId())).contains(superAdmin);
    }

    private User saveTenantUser(Tenant tenant) {
        return userRepository.save(new User(tenant, "Tenant admin", randomEmail(), "unused", null));
    }

    private String randomEmail() {
        return UUID.randomUUID() + "@example.test";
    }
}
