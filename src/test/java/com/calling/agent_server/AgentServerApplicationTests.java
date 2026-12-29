package com.calling.agent_server;

import com.calling.agent_server.support.PostgresIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import jakarta.persistence.EntityManager;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class AgentServerApplicationTests extends PostgresIntegrationTest {

	@Autowired
	private EntityManager entityManager;

	@Value("${spring.datasource.url}")
	private String datasourceUrl;

	@Autowired
	private Flyway flyway;

	@Test
	@Transactional
	void contextLoads() {
		assertThat(entityManager.createNativeQuery("select current_database()").getSingleResult())
				.isEqualTo(POSTGRES.getDatabaseName());
		assertThat(datasourceUrl).isEqualTo(POSTGRES.getJdbcUrl());
		assertThat(flyway.info().current()).isNotNull();
		assertThat(flyway.info().pending()).isEmpty();
	}

}
