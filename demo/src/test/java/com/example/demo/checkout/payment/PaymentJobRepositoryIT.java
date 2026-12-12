package com.example.demo.checkout.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.checkout.payment.repository.PaymentJobRepository;
import com.example.demo.fixture.checkout.CheckoutFixtures;
import com.example.demo.user.integration.PostgresTestSupport;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** T013: leasing, expired-lease recovery and conditional commits for durable jobs. */
@SpringBootTest
@TestPropertySource(properties = "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///payment_jobs")
class PaymentJobRepositoryIT extends PostgresTestSupport {
    private static final Instant T0 = Instant.parse("2026-12-11T01:00:00Z");
    @Autowired PaymentJobRepository jobs;
    @Autowired JdbcTemplate jdbc;

    @AfterEach void clean() { jdbc.execute("TRUNCATE users CASCADE"); }

    @Test
    void jobs_shouldLeaseOnceRecoverExpiredLeasesAndRejectStaleWorkers() throws Exception {
        long session = session();
        assertThat(jobs.schedule(session, PaymentJob.Type.EXPIRY_CHECK, T0.plusSeconds(10), T0)).isTrue();
        assertThat(jobs.schedule(session, PaymentJob.Type.EXPIRY_CHECK, T0.plusSeconds(99), T0)).isFalse();
        assertThat(jobs.claimDue("a", T0, T0.plusSeconds(60), 5)).isEmpty(); // not due yet

        Instant due = T0.plusSeconds(10);
        List<PaymentJob> first = jobs.claimDue("a", due, due.plusSeconds(60), 5);
        assertThat(first).singleElement().satisfies(job -> {
            assertThat(job.attempts()).isEqualTo(1);
            assertThat(job.type()).isEqualTo(PaymentJob.Type.EXPIRY_CHECK);
        });
        assertThat(jobs.claimDue("b", due.plusSeconds(30), due.plusSeconds(90), 5)).isEmpty(); // lease still held

        // The lease expired, so another worker takes over and the first worker's commit is rejected.
        Instant later = due.plusSeconds(61);
        PaymentJob taken = jobs.claimDue("b", later, later.plusSeconds(60), 5).get(0);
        assertThat(taken.attempts()).isEqualTo(2);
        assertThat(jobs.complete(taken.id(), "a", later)).isFalse();
        assertThat(jobs.reschedule(taken.id(), "a", later, "stale", later)).isFalse();
        assertThat(jobs.reschedule(taken.id(), "b", later.plusSeconds(30), "timeout", later)).isTrue();
        assertThat(jobs.claimDue("c", later.plusSeconds(29), later.plusSeconds(90), 5)).isEmpty();
        PaymentJob retried = jobs.claimDue("c", later.plusSeconds(30), later.plusSeconds(90), 5).get(0);
        assertThat(jobs.complete(retried.id(), "c", later)).isTrue();
        assertThat(jobs.claimDue("c", later.plusSeconds(999), later.plusSeconds(1999), 5)).isEmpty();
        // A finished job is history, so the same type can be scheduled again.
        assertThat(jobs.schedule(session, PaymentJob.Type.EXPIRY_CHECK, later, later)).isTrue();
    }

    @Test
    void claimDue_shouldGiveEachJobToExactlyOneConcurrentWorker() throws Exception {
        long session = session();
        for (PaymentJob.Type type : PaymentJob.Type.values()) jobs.schedule(session, type, T0, T0);
        var pool = Executors.newFixedThreadPool(5);
        try {
            List<Callable<Integer>> workers = java.util.stream.IntStream.range(0, 5).<Callable<Integer>>mapToObj(
                    n -> () -> jobs.claimDue("w" + n, T0, T0.plusSeconds(60), 2).size()).toList();
            int claimed = 0;
            for (var result : pool.invokeAll(workers)) claimed += result.get();
            assertThat(claimed).isEqualTo(PaymentJob.Type.values().length);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM checkout_payment_jobs WHERE attempts=1", Integer.class))
                    .isEqualTo(PaymentJob.Type.values().length);
        } finally { pool.shutdownNow(); }
    }

    private long session() {
        Long owner = CheckoutFixtures.customer(jdbc);
        Long method = jdbc.queryForObject("SELECT id FROM payment_methods WHERE code='VNPAY'", Long.class);
        Long request = jdbc.queryForObject("INSERT INTO checkout_requests(user_id,idempotency_key,fingerprint_version,request_fingerprint,"
                + "payment_method_id,created_at) VALUES (?,?,6,?,?,?) RETURNING id", Long.class,
                owner, "Job_test_key_" + System.nanoTime(), "a".repeat(64), method, Timestamp.from(T0));
        return jdbc.queryForObject("INSERT INTO checkout_payment_sessions(checkout_request_id,user_id,quote_total_vnd,points_used_vnd,"
                + "cash_payable_vnd,quoted_at,expires_at,hold_until,terminal_code,txn_ref,wire_amount,pay_create_date,pay_expire_date,"
                + "payment_url,created_at,updated_at) VALUES (?,?,50000,0,50000,?,?,?,'T',?,5000000,'x','y','u',?,?) RETURNING id",
                Long.class, request, owner, Timestamp.from(T0), Timestamp.from(T0.plusSeconds(900)), Timestamp.from(T0.plusSeconds(3600)),
                "REF" + System.nanoTime(), Timestamp.from(T0), Timestamp.from(T0));
    }
}
