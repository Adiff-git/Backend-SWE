package com.example.demo.checkout.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.dto.response.CheckoutOutcome;
import com.example.demo.config.CheckoutIntegrationSupport;
import com.example.demo.fixture.checkout.VnpayPaymentFixtures;
import com.example.demo.points.service.PointWalletService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** T016 / V02–V05 / V21b / V25: real PostgreSQL races between COD and VNPAY checkouts, keys and points. */
@TestPropertySource(properties = {
        "checkout.vnpay.enabled=true", "checkout.vnpay.tmn-code=TESTCODE", "checkout.vnpay.hash-secret=test-secret",
        "checkout.vnpay.return-url=https://shop.example.test/payment/return",
        "checkout.vnpay.ipn-url=https://shop.example.test/api/payments/vnpay/ipn"})
class VnpayCheckoutConcurrencyIT extends CheckoutIntegrationSupport {
    @Autowired CheckoutService checkout;
    @Autowired PointWalletService wallet;
    private long vnpay;

    @BeforeEach void enable() {
        jdbc.update("UPDATE payment_methods SET active=TRUE WHERE code='VNPAY'");
        vnpay = jdbc.queryForObject("SELECT id FROM payment_methods WHERE code='VNPAY'", Long.class);
    }

    @AfterEach void clean() {
        jdbc.update("UPDATE payment_methods SET active=FALSE WHERE code='VNPAY'");
        VnpayPaymentFixtures.clean(jdbc);
    }

    private record Result(CheckoutOutcome outcome, Throwable failure) { boolean ok() { return failure == null; } }

    /** Releases all callers together so their transactions overlap. */
    private List<Result> race(List<Callable<CheckoutOutcome>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        CountDownLatch ready = new CountDownLatch(calls.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Result>> futures = new ArrayList<>();
        for (var call : calls) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                try { return new Result(call.call(), null); } catch (Throwable failure) { return new Result(null, failure); }
            }));
        }
        ready.await();
        go.countDown();
        List<Result> results = new ArrayList<>();
        for (var future : futures) results.add(future.get());
        pool.shutdown();
        return results;
    }

    private Callable<CheckoutOutcome> place(String key, long method, long points) {
        return () -> checkout.place(fixture.owner(), key, new CheckoutRequest(fixture.address(), method, null,
                points == 0 ? null : BigDecimal.valueOf(points)));
    }

    private void fund(long amount) { wallet.creditPayment(fixture.owner(), amount, VnpayPaymentFixtures.session(jdbc, fixture.owner())); }

    private long count(String sql) { return jdbc.queryForObject(sql, Long.class, fixture.owner()); }

    /** Nothing may be left half done: claims, holds and the ledger must agree with the committed results. */
    private void assertConsistent() {
        long ledger = jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM point_ledger WHERE user_id=?", Long.class, fixture.owner());
        assertThat(jdbc.queryForObject("SELECT points FROM users WHERE id=?", Long.class, fixture.owner())).isEqualTo(ledger).isNotNegative();
        assertThat(count("SELECT count(*) FROM checkout_requests c WHERE c.user_id=? AND c.receipt_id IS NULL "
                + "AND NOT EXISTS (SELECT 1 FROM checkout_payment_sessions s WHERE s.checkout_request_id=c.id)")).as("orphan claims").isZero();
        assertThat(count("SELECT count(*) FROM checkout_holds h JOIN checkout_payment_sessions s ON s.id=h.session_id "
                + "WHERE s.user_id=? AND h.state='ACTIVE' AND s.state NOT IN ('AWAITING_PAYMENT','RECONCILING')")).as("orphan holds").isZero();
    }

    @Test
    void codAndVnpayOnTheSameCartLines_shouldCommitExactlyOneAndSpendPointsOnce() throws Exception {
        fund(25_000);
        var results = race(List.of(place("Race_cod_key_00001", 1L, 20_000), place("Race_vnp_key_00001", vnpay, 20_000)));

        assertThat(results.stream().filter(Result::ok)).hasSize(1);
        long orders = count("SELECT count(*) FROM orders WHERE customer_id=?");
        long sessions = count("SELECT count(*) FROM checkout_payment_sessions s JOIN checkout_requests c ON c.id=s.checkout_request_id WHERE s.user_id=? AND c.idempotency_key LIKE 'Race_%'");
        assertThat(orders + sessions).isEqualTo(1);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(5_000); // the 20,000 was spent once
        assertConsistent();
    }

    @Test
    void sameKeyAndPayload_shouldResolveToOneSessionAndOneHoldSet() throws Exception {
        List<Callable<CheckoutOutcome>> calls = new ArrayList<>();
        for (int i = 0; i < 6; i++) calls.add(place("Race_same_key_0001", vnpay, 0));
        var results = race(calls);

        assertThat(results.stream().filter(Result::ok).count()).isPositive();
        results.stream().filter(r -> !r.ok()).forEach(r -> assertThat(r.failure()).hasMessageContaining("processing")); // only a retryable busy signal
        assertThat(results.stream().filter(Result::ok).map(r -> r.outcome().session().paymentId()).distinct()).hasSize(1);
        assertThat(count("SELECT count(*) FROM checkout_payment_sessions s JOIN checkout_requests c ON c.id=s.checkout_request_id WHERE s.user_id=? AND c.idempotency_key LIKE 'Race_%'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM checkout_requests WHERE user_id=? AND idempotency_key LIKE 'Race_%'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM checkout_holds h JOIN checkout_payment_sessions s ON s.id=h.session_id WHERE s.user_id=?")).isEqualTo(1);
        assertConsistent();
    }

    @Test
    void sameKeyWithDifferentPayloads_shouldLetOneWinAndConflictTheRest() throws Exception {
        fund(20_000);
        var results = race(List.of(place("Race_mismatch_key_1", vnpay, 0), place("Race_mismatch_key_1", vnpay, 10_000),
                place("Race_mismatch_key_1", vnpay, 0), place("Race_mismatch_key_1", vnpay, 10_000)));

        assertThat(count("SELECT count(*) FROM checkout_payment_sessions s JOIN checkout_requests c ON c.id=s.checkout_request_id WHERE s.user_id=? AND c.idempotency_key LIKE 'Race_%'")).isEqualTo(1);
        assertThat(results.stream().filter(Result::ok).map(r -> r.outcome().session().paymentId()).distinct()).hasSize(1);
        long spent = 20_000 - wallet.balance(fixture.owner());
        assertThat(spent).isIn(0L, 10_000L); // exactly what the single winning payload asked for
        assertThat(results.stream().filter(r -> !r.ok()).map(r -> r.failure().getClass().getSimpleName()))
                .allMatch(name -> name.contains("Conflict") || name.contains("InProgress"));
        assertConsistent();
    }

    @Test
    void pointsRace_shouldNeverOverdrawWhenTwoCheckoutsAskForMoreThanTheBalance() throws Exception {
        fund(30_000);
        var results = race(List.of(place("Race_points_key_01", 1L, 25_000), place("Race_points_key_02", vnpay, 25_000)));

        assertThat(results.stream().filter(Result::ok)).hasSize(1);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(5_000);
        assertConsistent();
    }
}
