package com.example.demo.fixture.checkout;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.JdbcTemplate;

/** Database fixtures for VNPAY checkout tests: a registry claim and an awaiting-payment session. */
public final class VnpayPaymentFixtures {
    private static final AtomicLong SEQUENCE = new AtomicLong(System.nanoTime());

    private VnpayPaymentFixtures() {}

    /** A fresh {@code AWAITING_PAYMENT} session with a fifty thousand VND cash quote for the buyer. */
    public static long session(JdbcTemplate jdbc, long owner) {
        Instant now = Instant.now();
        long unique = SEQUENCE.incrementAndGet();
        Long method = jdbc.queryForObject("SELECT id FROM payment_methods WHERE code='VNPAY'", Long.class);
        Long request = jdbc.queryForObject("INSERT INTO checkout_requests(user_id,idempotency_key,fingerprint_version,request_fingerprint,"
                + "payment_method_id,created_at) VALUES (?,?,6,?,?,?) RETURNING id", Long.class,
                owner, "Fixture_key_" + unique, "a".repeat(64), method, Timestamp.from(now));
        return jdbc.queryForObject("INSERT INTO checkout_payment_sessions(checkout_request_id,user_id,quote_total_vnd,points_used_vnd,"
                + "cash_payable_vnd,quoted_at,expires_at,hold_until,terminal_code,txn_ref,wire_amount,pay_create_date,pay_expire_date,"
                + "payment_url,created_at,updated_at) VALUES (?,?,50000,0,50000,?,?,?,'FIXTURE',?,5000000,'20261211080000','20261211081500',"
                + "'https://pay.test',?,?) RETURNING id", Long.class, request, owner, Timestamp.from(now),
                Timestamp.from(now.plusSeconds(900)), Timestamp.from(now.plusSeconds(3600)), "FIX" + unique,
                Timestamp.from(now), Timestamp.from(now));
    }

    /**
     * Removes only the VNPAY payment and cancellation rows a test created. Truncate bypasses the immutability triggers.
     * CASCADE also clears the point ledger rows that reference a session, never the users or orders of other tests.
     */
    public static void clean(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        jdbc.execute("TRUNCATE order_cancellation_requests, checkout_holds, checkout_payment_evidence, checkout_payment_jobs, "
                + "checkout_payment_sessions, checkout_requests CASCADE");
    }
}
