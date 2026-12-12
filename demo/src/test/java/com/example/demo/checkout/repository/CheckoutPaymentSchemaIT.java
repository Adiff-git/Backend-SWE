package com.example.demo.checkout.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.fixture.checkout.CheckoutFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** T014: the request registry backfill and the payment session schema, on an upgraded database. */
class CheckoutPaymentSchemaIT {
    private static final Instant NOW = Instant.parse("2026-12-11T01:00:00Z");

    @Test
    void registryAndSessions_shouldBackfillLegacyClaimsAndEnforceTheirInvariants() {
        try (PostgreSQLContainer<?> database = new PostgreSQLContainer<>("postgres:17-alpine")) {
            database.start();
            DriverManagerDataSource source = new DriverManagerDataSource(database.getJdbcUrl(),
                    database.getUsername(), database.getPassword());
            JdbcTemplate jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).target("46").load().migrate();
            Long owner = CheckoutFixtures.customer(jdbc);
            new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(status -> {
                CheckoutFixtures.HistoricalOrder legacy = CheckoutFixtures.order(jdbc, owner);
                CheckoutFixtures.receipt(jdbc, owner, legacy, "Legacy_cod_key_123456");
            });
            String receiptBefore = jdbc.queryForObject("SELECT receipt_body::TEXT||location FROM checkout_receipts", String.class);

            Flyway.configure().dataSource(source).load().migrate();

            assertThat(jdbc.queryForObject("SELECT active FROM payment_methods WHERE code='VNPAY'", Boolean.class)).isFalse();
            assertThat(jdbc.queryForObject("SELECT id FROM payment_methods WHERE code='COD'", Long.class)).isEqualTo(1L);
            var claim = jdbc.queryForMap("SELECT * FROM checkout_requests");
            assertThat(claim.get("idempotency_key")).isEqualTo("Legacy_cod_key_123456");
            assertThat(claim.get("payment_method_id")).isEqualTo(1L);
            assertThat(claim.get("points_to_use")).isEqualTo(0L);
            assertThat(claim.get("receipt_id")).isEqualTo(jdbc.queryForObject("SELECT id FROM checkout_receipts", Long.class));
            assertThat(jdbc.queryForObject("SELECT receipt_body::TEXT||location FROM checkout_receipts", String.class))
                    .isEqualTo(receiptBefore);

            // One claim per user and key, across payment methods.
            Long vnpay = jdbc.queryForObject("SELECT id FROM payment_methods WHERE code='VNPAY'", Long.class);
            assertThatThrownBy(() -> claim(jdbc, owner, "Legacy_cod_key_123456", vnpay)).hasStackTraceContaining("uk_checkout_requests_user_key");
            assertThatThrownBy(() -> jdbc.update("UPDATE checkout_requests SET points_to_use=5")).hasStackTraceContaining("claim is immutable");
            assertThatThrownBy(() -> jdbc.update("DELETE FROM checkout_requests")).hasStackTraceContaining("are permanent");

            Long request = claim(jdbc, owner, "Vnpay_session_key_1234", vnpay);
            Long session = session(jdbc, owner, request, "REF1", 50_000, 10_000);
            assertThatThrownBy(() -> session(jdbc, owner, request, "REF2", 50_000, 0)).hasStackTraceContaining("uk_checkout_payment_sessions_request");
            Long other = claim(jdbc, owner, "Vnpay_session_key_5678", vnpay);
            assertThatThrownBy(() -> session(jdbc, owner, other, "REF1", 50_000, 0)).hasStackTraceContaining("uk_checkout_payment_sessions_txn_ref");
            assertThatThrownBy(() -> jdbc.update("UPDATE checkout_payment_sessions SET wire_amount=1 WHERE id=?", session))
                    .hasStackTraceContaining("ck_checkout_payment_sessions_amounts");
            assertThatThrownBy(() -> jdbc.update("UPDATE checkout_payment_sessions SET state='ORDER_CREATED' WHERE id=?", session))
                    .hasStackTraceContaining("ck_checkout_payment_sessions_order_state");
            assertThatThrownBy(() -> jdbc.update("UPDATE checkout_payment_sessions SET state='RECOVERY_CREDITED' WHERE id=?", session))
                    .hasStackTraceContaining("ck_checkout_payment_sessions_credit");
            jdbc.update("UPDATE checkout_payment_sessions SET provider_transaction_no='T1' WHERE id=?", session);
            assertThatThrownBy(() -> {
                Long second = session(jdbc, owner, other, "REF3", 50_000, 0);
                jdbc.update("UPDATE checkout_payment_sessions SET provider_transaction_no='T1' WHERE id=?", second);
            }).hasStackTraceContaining("uk_checkout_payment_sessions_provider_tx");

            // The ledger now points at a real session, and a retry cannot apply the same source twice.
            jdbc.update("UPDATE users SET points=10000 WHERE id=?", owner);
            jdbc.update("INSERT INTO point_ledger(user_id,entry_type,amount,balance_after,payment_session_id,created_at) "
                    + "VALUES (?,'ORDER_SPEND',-10000,0,?,?)", owner, session, Timestamp.from(NOW));
            assertThatThrownBy(() -> jdbc.update("INSERT INTO point_ledger(user_id,entry_type,amount,balance_after,payment_session_id,created_at) "
                    + "VALUES (?,'ORDER_SPEND',-1,0,?,?)", owner, session, Timestamp.from(NOW)))
                    .hasStackTraceContaining("uk_point_ledger_session_source");
            assertThatThrownBy(() -> jdbc.update("INSERT INTO point_ledger(user_id,entry_type,amount,balance_after,payment_session_id,created_at) "
                    + "VALUES (?,'HOLD_RELEASE',1,1,999999,?)", owner, Timestamp.from(NOW)))
                    .hasStackTraceContaining("fk_point_ledger_payment_session");

            // Holds: one active owner per cart line and voucher entitlement; resolved holds stay resolved.
            Long hold = hold(jdbc, session, 7L, null);
            assertThatThrownBy(() -> hold(jdbc, other(jdbc, owner, vnpay, "Vnpay_session_key_9999", "REF4"), 7L, null))
                    .hasStackTraceContaining("uk_checkout_holds_active_line");
            Long voucherHolder = hold(jdbc, session, 8L, 40L);
            assertThatThrownBy(() -> hold(jdbc, other(jdbc, owner, vnpay, "Vnpay_session_key_0000", "REF5"), 9L, 40L))
                    .hasStackTraceContaining("uk_checkout_holds_active_voucher");
            jdbc.update("UPDATE checkout_holds SET state='RELEASED', resolved_at=? WHERE id=?", Timestamp.from(NOW), hold);
            assertThatThrownBy(() -> jdbc.update("UPDATE checkout_holds SET state='ACTIVE', resolved_at=NULL WHERE id=?", hold))
                    .hasStackTraceContaining("cannot be reactivated");
            assertThatThrownBy(() -> jdbc.update("UPDATE checkout_holds SET quantity=9 WHERE id=?", voucherHolder))
                    .hasStackTraceContaining("cannot be reactivated");
            hold(jdbc, other(jdbc, owner, vnpay, "Vnpay_session_key_1111", "REF6"), 7L, null); // line free again after release

            // Evidence: deduplicated and immutable except for the acknowledgement.
            jdbc.update("INSERT INTO checkout_payment_evidence(session_id,txn_ref,source,dedupe_key,outcome,received_at) VALUES (?,?,?,?,?,?)",
                    session, "REF1", "IPN", "dedupe-1", "CAPTURED", Timestamp.from(NOW));
            assertThatThrownBy(() -> jdbc.update("INSERT INTO checkout_payment_evidence(session_id,txn_ref,source,dedupe_key,outcome,received_at) VALUES (?,?,?,?,?,?)",
                    session, "REF1", "IPN", "dedupe-1", "CAPTURED", Timestamp.from(NOW))).hasStackTraceContaining("uk_checkout_payment_evidence_dedupe");
            jdbc.update("UPDATE checkout_payment_evidence SET ack_code='00'");
            assertThatThrownBy(() -> jdbc.update("UPDATE checkout_payment_evidence SET outcome='NO_CAPTURE'"))
                    .hasStackTraceContaining("Payment evidence is immutable");

            // Jobs: one open job of a type per session.
            jdbc.update("INSERT INTO checkout_payment_jobs(session_id,job_type,run_at,created_at,updated_at) VALUES (?,?,?,?,?)",
                    session, "EXPIRY_CHECK", Timestamp.from(NOW), Timestamp.from(NOW), Timestamp.from(NOW));
            assertThatThrownBy(() -> jdbc.update("INSERT INTO checkout_payment_jobs(session_id,job_type,run_at,created_at,updated_at) VALUES (?,?,?,?,?)",
                    session, "EXPIRY_CHECK", Timestamp.from(NOW), Timestamp.from(NOW), Timestamp.from(NOW)))
                    .hasStackTraceContaining("uk_checkout_payment_jobs_open");
            jdbc.update("UPDATE checkout_payment_jobs SET state='DONE'");
            jdbc.update("INSERT INTO checkout_payment_jobs(session_id,job_type,run_at,created_at,updated_at) VALUES (?,?,?,?,?)",
                    session, "EXPIRY_CHECK", Timestamp.from(NOW), Timestamp.from(NOW), Timestamp.from(NOW));
            assertThatThrownBy(() -> jdbc.update("UPDATE checkout_payment_jobs SET state='CLAIMED' WHERE state='SCHEDULED'"))
                    .hasStackTraceContaining("ck_checkout_payment_jobs_lease");
        }
    }

    private static Long other(JdbcTemplate jdbc, Long owner, Long method, String key, String ref) {
        return session(jdbc, owner, claim(jdbc, owner, key, method), ref, 50_000, 0);
    }

    private static Long claim(JdbcTemplate jdbc, Long owner, String key, Long method) {
        return jdbc.queryForObject("INSERT INTO checkout_requests(user_id,idempotency_key,fingerprint_version,request_fingerprint,"
                + "payment_method_id,created_at) VALUES (?,?,6,?,?,?) RETURNING id", Long.class,
                owner, key, "a".repeat(64), method, Timestamp.from(NOW));
    }

    private static Long session(JdbcTemplate jdbc, Long owner, Long request, String ref, long total, long points) {
        long cash = total - points;
        return jdbc.queryForObject("INSERT INTO checkout_payment_sessions(checkout_request_id,user_id,quote_total_vnd,points_used_vnd,"
                + "cash_payable_vnd,quoted_at,expires_at,hold_until,terminal_code,txn_ref,wire_amount,pay_create_date,pay_expire_date,"
                + "payment_url,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,'TERM',?,?,'20261211080000','20261211081500','https://pay.test',?,?) RETURNING id",
                Long.class, request, owner, total, points, cash, Timestamp.from(NOW), Timestamp.from(NOW.plusSeconds(900)),
                Timestamp.from(NOW.plusSeconds(3600)), ref, cash * 100, Timestamp.from(NOW), Timestamp.from(NOW));
    }

    private static Long hold(JdbcTemplate jdbc, Long session, Long line, Long voucher) {
        return jdbc.queryForObject("INSERT INTO checkout_holds(session_id,cart_item_id,product_variant_id,quantity,voucher_entitlement_id,created_at) "
                + "VALUES (?,?,gen_random_uuid(),1,?,?) RETURNING id", Long.class, session, line, voucher, Timestamp.from(NOW));
    }
}
