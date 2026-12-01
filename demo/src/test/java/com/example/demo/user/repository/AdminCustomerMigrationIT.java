package com.example.demo.user.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

class AdminCustomerMigrationIT {
    @Test
    void migration_shouldPreserveV33UserAndSessionRowsAndAddSuspensionReason() {
        try (var postgres = new PostgreSQLContainer<>("postgres:17-alpine")) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).target("33").load().migrate();
            long buyer = jdbc.queryForObject("""
                    INSERT INTO users(username,password,account_status,joined_at)
                    VALUES ('customer-v33','fixture','ACTIVE',now()) RETURNING id
                    """, Long.class);
            UUID existing = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO authentication_sessions VALUES (
                        ?, ?, now(), now()+interval '604800 seconds', now(), 'PASSWORD_CHANGED'
                    )
                    """, existing, buyer);
            var userBefore = jdbc.queryForMap("SELECT * FROM users WHERE id=?", buyer);
            var sessionBefore = jdbc.queryForMap("SELECT * FROM authentication_sessions WHERE id=?", existing);
            var history = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank");

            assertThat(Flyway.configure().dataSource(source).target("34").load().migrate().migrationsExecuted).isOne();

            assertThat(jdbc.queryForMap("SELECT * FROM users WHERE id=?", buyer)).isEqualTo(userBefore);
            assertThat(jdbc.queryForMap("SELECT * FROM authentication_sessions WHERE id=?", existing)).isEqualTo(sessionBefore);
            assertThat(jdbc.queryForList("SELECT * FROM flyway_schema_history WHERE version<>'34' ORDER BY installed_rank")).isEqualTo(history);
            assertThat(jdbc.queryForList("SELECT * FROM admin_customer_suspensions")).isEmpty();
            jdbc.update("UPDATE authentication_sessions SET revocation_reason='ACCOUNT_SUSPENDED' WHERE id=?", existing);
            assertThatThrownBy(() -> jdbc.update("UPDATE authentication_sessions SET revoked_at=NULL WHERE id=?", existing))
                    .hasStackTraceContaining("ck_authentication_sessions_revocation");
        }
    }

    @Test
    void migration_shouldPreservePriorAuditAndAllowMultipleImmutableCycles() {
        try (var postgres = new PostgreSQLContainer<>("postgres:17-alpine")) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).target("34").load().migrate();
            long buyer = insertUser(jdbc, "buyer-v34", "SUSPENDED");
            long admin = insertUser(jdbc, "admin-v34", "ACTIVE");
            jdbc.update("""
                    INSERT INTO admin_customer_suspensions (customer_id, actor_user_id, suspended_at, reason, internal_note)
                    VALUES (?,?,now(),'Historical reason','Historical note')
                    """, buyer, admin);
            var auditBefore = jdbc.queryForMap("""
                    SELECT customer_id, actor_user_id, suspended_at, reason, internal_note
                    FROM admin_customer_suspensions WHERE customer_id=?
                    """, buyer);
            var priorHistory = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank");

            assertThat(Flyway.configure().dataSource(source).target("35").load().migrate().migrationsExecuted).isOne();

            assertThat(jdbc.queryForMap("""
                    SELECT customer_id, actor_user_id, suspended_at, reason, internal_note
                    FROM admin_customer_suspensions WHERE customer_id=?
                    """, buyer)).isEqualTo(auditBefore);
            assertThat(jdbc.queryForList("SELECT * FROM flyway_schema_history WHERE version<>'35' ORDER BY installed_rank"))
                    .isEqualTo(priorHistory);
            jdbc.update("""
                    INSERT INTO admin_customer_reactivations (customer_id, actor_user_id, verification_case_reference,
                      previous_status, new_status, reactivated_at)
                    VALUES (?,?,'CASE-1','SUSPENDED','ACTIVE',now())
                    """, buyer, admin);
            jdbc.update("""
                    INSERT INTO admin_customer_suspensions (customer_id, actor_user_id, suspended_at, reason, internal_note)
                    VALUES (?,?,now(),'Next reason','Next note')
                    """, buyer, admin);
            assertThat(jdbc.queryForObject("SELECT count(DISTINCT id) FROM admin_customer_suspensions WHERE customer_id=?",
                    Long.class, buyer)).isEqualTo(2);
            assertThatThrownBy(() -> jdbc.update("UPDATE admin_customer_suspensions SET reason='rewritten' WHERE customer_id=?", buyer))
                    .hasStackTraceContaining("Administrative customer history is immutable");
            assertThatThrownBy(() -> jdbc.update("DELETE FROM admin_customer_reactivations WHERE customer_id=?", buyer))
                    .hasStackTraceContaining("Administrative customer history is immutable");
        }
    }

    private long insertUser(JdbcTemplate jdbc, String username, String status) {
        return jdbc.queryForObject("""
                INSERT INTO users(username,password,account_status,joined_at)
                VALUES (?, 'fixture', ?, now()) RETURNING id
                """, Long.class, username, status);
    }
}
