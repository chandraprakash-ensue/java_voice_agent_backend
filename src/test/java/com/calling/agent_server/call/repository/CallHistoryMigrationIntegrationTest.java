package com.calling.agent_server.call.repository;

import com.calling.agent_server.support.PostgresIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CallHistoryMigrationIntegrationTest extends PostgresIntegrationTest {

    private static final List<String> TABLES = List.of("call_logs", "call_turns", "call_transcript_lines", "call_recordings");

    @Test
    void upgradesV6AndBlocksSupabaseApiRolesEvenWithDefaultGrants() throws SQLException {
        String database = "call_history_" + UUID.randomUUID().toString().replace("-", "");
        String url = POSTGRES.getJdbcUrl().replace(POSTGRES.getDatabaseName(), database);
        boolean anonCreated = false;
        boolean authenticatedCreated = false;

        try (var connection = connect(POSTGRES.getJdbcUrl()); var statement = connection.createStatement()) {
            try {
                statement.execute("CREATE DATABASE " + database);
                statement.execute("CREATE ROLE anon NOLOGIN");
                anonCreated = true;
                statement.execute("CREATE ROLE authenticated NOLOGIN");
                authenticatedCreated = true;

                flyway(url, "6").migrate();
                try (var legacyConnection = connect(url); var legacy = legacyConnection.createStatement()) {
                    legacy.executeUpdate("""
                            WITH new_tenant AS (
                                INSERT INTO voice_agent_platform.tenants (business_name)
                                VALUES ('Existing tenant') RETURNING id
                            ), new_user AS (
                                INSERT INTO voice_agent_platform.users (tenant_id, full_name, email, password_hash, role)
                                SELECT id, 'Existing user', 'existing@example.test', 'unused', 'TENANT_ADMIN'
                                FROM new_tenant RETURNING id, tenant_id
                            )
                            INSERT INTO voice_agent_platform.agents (id, tenant_id, title, system_prompt, opening_message, created_by)
                            SELECT gen_random_uuid(), tenant_id, 'Existing agent', 'Prompt', 'Greeting', id FROM new_user
                            """);
                    legacy.execute("GRANT USAGE ON SCHEMA voice_agent_platform TO anon, authenticated");
                    legacy.execute("ALTER DEFAULT PRIVILEGES IN SCHEMA voice_agent_platform GRANT ALL ON TABLES TO anon, authenticated, PUBLIC");
                }

                flyway(url, "7").migrate();

                try (var migratedConnection = connect(url); var migrated = migratedConnection.createStatement()) {
                    assertThat(count(migrated, "agents")).isEqualTo(1);
                    assertApiPrivilegesRevoked(migrated);
                    migrated.executeUpdate("""
                            INSERT INTO voice_agent_platform.call_logs (tenant_id, agent_id, direction)
                            SELECT tenant_id, id, 'OUTBOUND' FROM voice_agent_platform.agents
                            """);
                    migrated.executeUpdate("INSERT INTO voice_agent_platform.call_turns (call_id, turn_index) SELECT id, 1 FROM voice_agent_platform.call_logs");
                    migrated.executeUpdate("INSERT INTO voice_agent_platform.call_transcript_lines (call_id, seq, role, content) SELECT id, 1, 'USER', 'Test' FROM voice_agent_platform.call_logs");
                    migrated.executeUpdate("INSERT INTO voice_agent_platform.call_recordings (call_id) SELECT id FROM voice_agent_platform.call_logs");

                    for (String table : TABLES) {
                        assertThat(count(migrated, table)).isEqualTo(1);
                        // Simulate another grant after migration and verify RLS still blocks direct reads.
                        migrated.execute("GRANT SELECT ON voice_agent_platform." + table + " TO anon, authenticated");
                    }
                    for (String role : List.of("anon", "authenticated")) {
                        migrated.execute("SET ROLE " + role);
                        try {
                            for (String table : TABLES) {
                                assertThat(count(migrated, table)).isZero();
                            }
                        } finally {
                            migrated.execute("RESET ROLE");
                        }
                    }
                }
            } finally {
                statement.execute("DROP DATABASE IF EXISTS " + database);
                if (authenticatedCreated) {
                    statement.execute("DROP ROLE authenticated");
                }
                if (anonCreated) {
                    statement.execute("DROP ROLE anon");
                }
            }
        }
    }

    private void assertApiPrivilegesRevoked(Statement statement) throws SQLException {
        try (var rows = statement.executeQuery("""
                SELECT c.relname, c.relrowsecurity,
                    has_table_privilege('anon', c.oid, 'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER') AS anon_access,
                    has_table_privilege('authenticated', c.oid, 'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER') AS authenticated_access
                FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'voice_agent_platform'
                    AND c.relname IN ('call_logs', 'call_turns', 'call_transcript_lines', 'call_recordings')
                """)) {
            int count = 0;
            while (rows.next()) {
                assertThat(rows.getBoolean("relrowsecurity")).as(rows.getString("relname")).isTrue();
                assertThat(rows.getBoolean("anon_access")).isFalse();
                assertThat(rows.getBoolean("authenticated_access")).isFalse();
                count++;
            }
            assertThat(count).isEqualTo(TABLES.size());
        }
    }

    private long count(Statement statement, String table) throws SQLException {
        try (var rows = statement.executeQuery("SELECT count(*) FROM voice_agent_platform." + table)) {
            rows.next();
            return rows.getLong(1);
        }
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
