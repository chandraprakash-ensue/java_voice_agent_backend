package com.calling.agent_server.tenant.repository;

import com.calling.agent_server.support.PostgresIntegrationTest;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.enums.TenantStatus;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class TenantPersistenceIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void createsBothTimestampsAndOnlyRefreshesUpdatedAtOnChange() throws InterruptedException {
        UUID id = tenantRepository.saveAndFlush(new Tenant("Timestamp test", null)).getId();
        entityManager.clear();

        Tenant tenant = tenantRepository.findById(id).orElseThrow();
        Instant createdAt = tenant.getCreatedAt();
        Instant updatedAt = tenant.getUpdatedAt();
        assertThat(createdAt).isNotNull();
        assertThat(updatedAt).isAfterOrEqualTo(createdAt);

        Thread.sleep(20);
        ReflectionTestUtils.setField(tenant, "status", TenantStatus.ACTIVE);
        tenantRepository.saveAndFlush(tenant);
        entityManager.clear();

        Tenant updated = tenantRepository.findById(id).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(updated.getCreatedAt()).isEqualTo(createdAt);
        assertThat(updated.getUpdatedAt()).isAfter(updatedAt);
    }
}
