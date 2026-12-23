package com.calling.agent_server.agent;

import com.calling.agent_server.support.PostgresIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentStatusMigrationIntegrationTest extends PostgresIntegrationTest {

    @Test
    void upgradesV7AgentStatusesAndPreservesAgentsAndCallHistory() throws SQLException {
        String database = "agent_status_" + UUID.randomUUID().toString().replace("-", "");
        String url = POSTGRES.getJdbcUrl().replace(POSTGRES.getDatabaseName(), database);

        try (var connection = connect(POSTGRES.getJdbcUrl()); var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + database);
            try {
                flyway(url, "7").migrate();
                Map<String, String> originalAgents;
                Map<String, String> originalCalls;
                try (var legacyConnection = connect(url); var legacy = legacyConnection.createStatement()) {
                    legacy.executeUpdate("""
                            WITH new_tenant AS (
                                INSERT INTO voice_agent_platform.tenants (business_name, status)
                                VALUES ('Existing tenant', 'ACTIVE') RETURNING id
                            ), new_user AS (
                                INSERT INTO voice_agent_platform.users (tenant_id, full_name, email, password_hash, role)
                                SELECT id, 'Existing user', 'existing@example.test', 'unused', 'TENANT_ADMIN'
                                FROM new_tenant RETURNING id, tenant_id
                            )
                            INSERT INTO voice_agent_platform.agents
                                (id, tenant_id, title, system_prompt, opening_message, settings, status, created_by, deleted_at)
                            SELECT gen_random_uuid(), tenant_id, fixture.title, 'Prompt', 'Greeting',
                                '{"language":"en-IN"}'::jsonb, fixture.status, id,
                                CASE WHEN fixture.deleted THEN CURRENT_TIMESTAMP END
                            FROM new_user CROSS JOIN (VALUES
                                ('draft', 'DRAFT', false),
                                ('active', 'ACTIVE', false),
                                ('inactive', 'INACTIVE', false),
                                ('deleted', 'ACTIVE', true)
                            ) AS fixture(title, status, deleted)
                            """);
                    legacy.executeUpdate("""
                            INSERT INTO voice_agent_platform.call_logs (tenant_id, agent_id, direction)
                            SELECT tenant_id, id, 'INBOUND' FROM voice_agent_platform.agents WHERE title = 'active'
                            """);
                    originalAgents = agentSnapshots(legacy);
                    originalCalls = callSnapshots(legacy);
                }

                flyway(url, "8").migrate();

                try (var migratedConnection = connect(url); var migrated = migratedConnection.createStatement()) {
                    assertThat(agentSnapshots(migrated)).isEqualTo(originalAgents);
                    assertThat(callSnapshots(migrated)).isEqualTo(originalCalls);
                    assertThat(readMap(migrated, "SELECT title, status FROM voice_agent_platform.agents"))
                            .containsExactlyInAnyOrderEntriesOf(Map.of(
                                    "draft", "DRAFT",
                                    "active", "PUBLISHED",
                                    "inactive", "DRAFT",
                                    "deleted", "PUBLISHED"));

                    migrated.executeUpdate("""
                            INSERT INTO voice_agent_platform.agents
                                (id, tenant_id, title, system_prompt, opening_message, created_by)
                            SELECT gen_random_uuid(), tenant_id, 'new', 'Prompt', 'Greeting', created_by
                            FROM voice_agent_platform.agents WHERE title = 'draft'
                            """);
                    assertThat(readMap(migrated, "SELECT title, status FROM voice_agent_platform.agents"))
                            .containsEntry("new", "DRAFT");
                    migrated.executeUpdate("UPDATE voice_agent_platform.agents SET status = 'ARCHIVED' WHERE title = 'new'");
                    assertThat(readMap(migrated, "SELECT title, status FROM voice_agent_platform.agents"))
                            .containsEntry("new", "ARCHIVED");

                    for (String invalid : List.of("ACTIVE", "INACTIVE", "UNKNOWN")) {
                        try (var update = migratedConnection.prepareStatement(
                                "UPDATE voice_agent_platform.agents SET status = ? WHERE title = 'new'")) {
                            update.setString(1, invalid);
                            assertThatThrownBy(update::executeUpdate)
                                    .isInstanceOf(SQLException.class)
                                    .satisfies(exception -> assertThat(((SQLException) exception).getSQLState()).isEqualTo("23514"));
                        }
                    }
                }
            } finally {
                statement.execute("DROP DATABASE IF EXISTS " + database);
            }
        }
    }

    private Map<String, String> agentSnapshots(Statement statement) throws SQLException {
        return readMap(statement, "SELECT id::text, (to_jsonb(a) - 'status')::text FROM voice_agent_platform.agents a");
    }

    private Map<String, String> callSnapshots(Statement statement) throws SQLException {
        return readMap(statement, "SELECT id::text, to_jsonb(c)::text FROM voice_agent_platform.call_logs c");
    }

    private Map<String, String> readMap(Statement statement, String query) throws SQLException {
        Map<String, String> result = new HashMap<>();
        try (var rows = statement.executeQuery(query)) {
            while (rows.next()) {
                result.put(rows.getString(1), rows.getString(2));
            }
        }
        return result;
    }

    private Flyway flyway(String url, String target) {
        return Flyway.configure().dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("voice_agent_platform").defaultSchema("voice_agent_platform")
                .locations("classpath:db/migration").target(target).load();
    }

    private Connection connect(String url) throws SQLException {
        return DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
