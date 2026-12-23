package com.calling.agent_server.user.repository;

import com.calling.agent_server.support.PostgresIntegrationTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmailMigrationIntegrationTest extends PostgresIntegrationTest {

    private String database;
    private String url;

    @BeforeEach
    void createLegacyDatabase() throws SQLException {
        database = "migration_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = connect(POSTGRES.getJdbcUrl()); var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + database);
        }
        url = POSTGRES.getJdbcUrl().replace(POSTGRES.getDatabaseName(), database);
        flyway("2").migrate();
    }

    @AfterEach
    void dropLegacyDatabase() throws SQLException {
        try (var connection = connect(POSTGRES.getJdbcUrl()); var statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + database);
        }
    }

    @Test
    void normalizesLegacyUsersAndPreservesIdentityAndVerification() throws SQLException {
        UUID changed = insertUser("\t OLD@EXAMPLE.TEST \r");
        UUID unchanged = insertUser("existing@example.test");
        flyway("3").migrate();

        try (var connection = connect(url); var statement = connection.prepareStatement("""
                select email, password_hash, created_at = email_verified_at as verification_preserved,
                       updated_at > created_at as modified
                from voice_agent_platform.users where id = ?
                """)) {
            statement.setObject(1, changed);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString("email")).isEqualTo("old@example.test");
                assertThat(rows.getString("password_hash")).isEqualTo("test-hash");
                assertThat(rows.getBoolean("verification_preserved")).isTrue();
                assertThat(rows.getBoolean("modified")).isTrue();
            }
            statement.setObject(1, unchanged);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString("email")).isEqualTo("existing@example.test");
                assertThat(rows.getBoolean("modified")).isFalse();
            }
        }

        assertThatThrownBy(() -> insertUser("old@example.test")).isInstanceOf(SQLException.class)
                .satisfies(exception -> assertThat(((SQLException) exception).getSQLState()).isEqualTo("23505"));
        assertThatThrownBy(() -> insertUser("  other@example.test  ")).isInstanceOf(SQLException.class)
                .satisfies(exception -> assertThat(((SQLException) exception).getSQLState()).isEqualTo("23514"));
    }

    @Test
    void collisionAbortsMigrationWithoutChangingEitherAccount() throws SQLException {
        insertUser("owner@example.test");
        insertUser(" OWNER@EXAMPLE.TEST ");
        assertThatThrownBy(() -> flyway("3").migrate()).isInstanceOf(FlywayException.class)
                .hasMessageContaining("Email normalization blocked");

        try (var connection = connect(url); var statement = connection.createStatement();
             var rows = statement.executeQuery("select email from voice_agent_platform.users")) {
            List<String> emails = new ArrayList<>();
            while (rows.next()) {
                emails.add(rows.getString(1));
            }
            assertThat(emails).containsExactlyInAnyOrder(" OWNER@EXAMPLE.TEST ", "owner@example.test");
        }
    }

    private Flyway flyway(String target) {
        return Flyway.configure().dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("voice_agent_platform").defaultSchema("voice_agent_platform")
                .locations("classpath:db/migration").target(target).load();
    }

    private UUID insertUser(String email) throws SQLException {
        UUID id = UUID.randomUUID();
        try (var connection = connect(url); var statement = connection.prepareStatement("""
                INSERT INTO voice_agent_platform.users
                    (id, full_name, email, password_hash, role, created_at, updated_at, email_verified_at)
                VALUES (?, 'Test user', ?, 'test-hash', 'SUPER_ADMIN',
                    '2025-01-01T00:00:00Z', '2025-01-01T00:00:00Z', '2025-01-01T00:00:00Z')
                """)) {
            statement.setObject(1, id);
            statement.setString(2, email);
            statement.executeUpdate();
        }
        return id;
    }

    private Connection connect(String jdbcUrl) throws SQLException {
        return DriverManager.getConnection(jdbcUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
