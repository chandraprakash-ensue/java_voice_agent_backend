package com.calling.agent_server.plan;

import com.calling.agent_server.support.PostgresIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class FreePlanMigrationIntegrationTest extends PostgresIntegrationTest {
    @Test
    void movesAutomaticBasicAssignmentsWithoutResettingTheAllowanceOrOpenHold() throws SQLException {
        String database = "free_plan_" + UUID.randomUUID().toString().replace("-", "");
        String url = POSTGRES.getJdbcUrl().replace(POSTGRES.getDatabaseName(), database);
        try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var command = connection.createStatement()) {
            command.execute("CREATE DATABASE " + database);
            try {
                migrate(url, "15");
                try (var legacy = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                     var sql = legacy.createStatement()) {
                    sql.execute("SET search_path = voice_agent_platform,pg_catalog");
                    sql.execute("""
                            INSERT INTO tenants(business_name,status,review_status,trial_status,trial_reviewed_at,plan_id)
                            SELECT 'Already funded','ACTIVE','REJECTED','APPROVED',now(),id FROM credit_plans WHERE starter
                            """);
                    sql.execute("""
                            INSERT INTO users(tenant_id,full_name,email,password_hash,role)
                            SELECT id,'Owner','owner@example.test','unused','TENANT_ADMIN' FROM tenants
                            """);
                    sql.execute("""
                            INSERT INTO agents(id,tenant_id,title,system_prompt,opening_message,created_by)
                            SELECT gen_random_uuid(),tenant_id,'Agent','Prompt','Hello',id FROM users
                            """);
                    sql.execute("INSERT INTO call_logs(tenant_id,agent_id,direction) SELECT tenant_id,id,'OUTBOUND' FROM agents");
                    sql.execute("INSERT INTO wallets(tenant_id,currency,balance_minor,reserved_minor) SELECT id,'USD',957,100 FROM tenants");
                    sql.execute("""
                            INSERT INTO wallet_transactions(tenant_id,kind,amount_minor,credit_key)
                            SELECT id,'CREDIT',1000,'trial-usd-v1' FROM tenants
                            """);
                    sql.execute("""
                            INSERT INTO wallet_holds(tenant_id,call_id,rate_per_minute_minor,max_seconds,amount_minor)
                            SELECT tenant_id,id,20,300,100 FROM call_logs
                            """);
                }
                migrate(url, "16");
                try (var upgraded = DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
                     var sql = upgraded.createStatement()) {
                    sql.execute("SET search_path = voice_agent_platform,pg_catalog");
                    try (var rows = sql.executeQuery("""
                            SELECT p.name,p.agent_limit,p.rate_per_minute_minor,p.max_call_seconds,
                                   t.trial_status,t.review_status,w.balance_minor,w.reserved_minor,
                                   h.rate_per_minute_minor,h.max_seconds,x.amount_minor
                            FROM tenants t JOIN credit_plans p ON p.id=t.plan_id
                            JOIN wallets w ON w.tenant_id=t.id JOIN wallet_holds h ON h.tenant_id=t.id
                            JOIN wallet_transactions x ON x.tenant_id=t.id
                            """)) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getString(1)).isEqualTo("Free");
                        assertThat(rows.getInt(2)).isEqualTo(1);
                        assertThat(rows.getInt(3)).isEqualTo(30);
                        assertThat(rows.getInt(4)).isEqualTo(250);
                        assertThat(rows.getString(5)).isEqualTo("APPROVED");
                        assertThat(rows.getString(6)).isEqualTo("REJECTED");
                        assertThat(rows.getLong(7)).isEqualTo(957);
                        assertThat(rows.getLong(8)).isEqualTo(100);
                        assertThat(rows.getInt(9)).isEqualTo(20);
                        assertThat(rows.getInt(10)).isEqualTo(300);
                        assertThat(rows.getLong(11)).isEqualTo(1000);
                        assertThat(rows.next()).isFalse();
                    }
                }
            } finally {
                command.execute("DROP DATABASE " + database);
            }
        }
    }

    private void migrate(String url, String target) {
        Flyway.configure().dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("voice_agent_platform").defaultSchema("voice_agent_platform")
                .locations("classpath:db/migration").target(target).load().migrate();
    }
}
