package com.example.demo.points;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.points.exception.InsufficientPointsException;
import com.example.demo.points.exception.PointsInvalidException;
import com.example.demo.points.exception.PointsKeyConflictException;
import com.example.demo.fixture.checkout.VnpayPaymentFixtures;
import com.example.demo.points.service.PointWalletService;
import com.example.demo.user.integration.PostgresTestSupport;
import com.example.demo.user.service.UserService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** V22 and V25 (ledger part) and V21b (points races): real PostgreSQL, real commits. */
@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///points_wallet",
        "spring.datasource.hikari.maximum-pool-size=16"
})
class PointWalletServiceIT extends PostgresTestSupport {
    @Autowired PointWalletService wallet;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired UserService users;
    @Autowired PasswordEncoder passwords;
    private final AtomicInteger sessions = new AtomicInteger(1000);

    @AfterEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
    }

    @Test
    void everySourceAppliesOnceAndRetriesReturnTheRecordedEntry() {
        long user = user(0);
        long session = VnpayPaymentFixtures.session(jdbc, user);
        wallet.creditPayment(user, 50_000, VnpayPaymentFixtures.session(jdbc, user));

        var spent = wallet.spendForSession(user, 10_000, session);
        assertThat(wallet.spendForSession(user, 10_000, session).getId()).isEqualTo(spent.getId());
        assertThat(wallet.balance(user)).isEqualTo(40_000);

        var released = wallet.releaseHold(user, 10_000, session);
        assertThat(wallet.releaseHold(user, 10_000, session).getId()).isEqualTo(released.getId());
        assertThat(wallet.balance(user)).isEqualTo(50_000);
        assertThat(released.getBalanceAfter()).isEqualTo(50_000);

        long late = VnpayPaymentFixtures.session(jdbc, user);
        wallet.creditPayment(user, 7_000, late);
        wallet.creditPayment(user, 7_000, late);
        assertThat(wallet.balance(user)).isEqualTo(57_000);
        assertThat(rows(user)).isEqualTo(4);
        assertLedgerMatchesBalance(user);
    }

    @Test
    void anOverdrawIsRejectedWithoutAnyChange() {
        long user = user(5_000);
        assertThatThrownBy(() -> wallet.spendForSession(user, 5_001, VnpayPaymentFixtures.session(jdbc, user)))
                .isInstanceOf(InsufficientPointsException.class);
        assertThatThrownBy(() -> wallet.cashOut(admin(), user, 5_001, "Store A", key()))
                .isInstanceOf(InsufficientPointsException.class);
        assertThat(wallet.balance(user)).isEqualTo(5_000);
        assertThat(rows(user)).isEqualTo(1);
        assertThatThrownBy(() -> wallet.spendForSession(user, 0, VnpayPaymentFixtures.session(jdbc, user)))
                .isInstanceOf(PointsInvalidException.class);
        assertThatThrownBy(() -> wallet.creditPayment(user, -1, VnpayPaymentFixtures.session(jdbc, user)))
                .isInstanceOf(PointsInvalidException.class);
    }

    @Test
    void aRolledBackCallerLeavesNoBalanceChangeAndNoLedgerEntry() {
        long user = user(20_000);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            wallet.spendForSession(user, 12_000, VnpayPaymentFixtures.session(jdbc, user));
            throw new IllegalStateException("checkout rejected after the debit");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(wallet.balance(user)).isEqualTo(20_000);
        assertThat(rows(user)).isEqualTo(1);
    }

    @Test
    void theDatabaseEnforcesTheWalletInvariants() {
        long user = user(1_000);
        long session = VnpayPaymentFixtures.session(jdbc, user);
        wallet.creditPayment(user, 500, session);
        assertThatThrownBy(() -> jdbc.update("UPDATE users SET points=-1 WHERE id=?", user))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE point_ledger SET amount=amount+1 WHERE user_id=?", user))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM point_ledger WHERE user_id=?", user))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("immutable");
        assertThatThrownBy(() -> insert(user, "PAYMENT_CREDIT", 10, 1_510, "NULL", session, "NULL", "NULL", "NULL"))
                .as("the same source twice").isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insert(user, "PAYMENT_CREDIT", -10, 1_490, "NULL", 77, "NULL", "NULL", "NULL"))
                .as("a credit with a negative amount").isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insert(user, "ORDER_SPEND", -10, 1_490, "NULL", "NULL", "NULL", "NULL", "NULL"))
                .as("a spend with no source").isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insert(user, "CASH_OUT", -10, 1_490, "NULL", "NULL", admin(), "' '", "'k'"))
                .as("a cash-out with a blank note").isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insert(user, "CASH_OUT", -10, -1, "NULL", "NULL", admin(), "'n'", "'k'"))
                .as("a negative balance after").isInstanceOf(DataAccessException.class);
        assertThat(rows(user)).isEqualTo(2);
    }

    @Test
    void cashOutKeysReplayRecordedEntriesAndRejectDifferentRequests() {
        long user = user(30_000);
        long other = user(30_000);
        long admin = admin();
        String key = key();
        var first = wallet.cashOut(admin, user, 10_000, "Store A, received by the customer", key);
        assertThat(first.getAdminId()).isEqualTo(admin);
        assertThat(wallet.cashOut(admin, user, 10_000, "Store A, received by the customer", key).getId())
                .isEqualTo(first.getId());
        assertThat(wallet.balance(user)).isEqualTo(20_000);
        assertThatThrownBy(() -> wallet.cashOut(admin, user, 9_000, "Store A, received by the customer", key))
                .isInstanceOf(PointsKeyConflictException.class);
        assertThatThrownBy(() -> wallet.cashOut(admin, user, 10_000, "Another note", key))
                .isInstanceOf(PointsKeyConflictException.class);
        assertThatThrownBy(() -> wallet.cashOut(admin, other, 10_000, "Store A, received by the customer", key))
                .isInstanceOf(PointsKeyConflictException.class);
        assertThat(wallet.balance(user)).isEqualTo(20_000);
        assertThat(wallet.balance(other)).isEqualTo(30_000);
    }

    @Test
    void concurrentSpendsNeverOverdraw() throws Exception {
        long user = user(10_000);
        var results = race(8, index -> () -> wallet.spendForSession(user, 3_000, VnpayPaymentFixtures.session(jdbc, user)));
        assertThat(results.stream().filter(r -> r == null).count()).isEqualTo(3);
        assertThat(results.stream().filter(r -> r instanceof InsufficientPointsException).count()).isEqualTo(5);
        assertThat(wallet.balance(user)).isEqualTo(1_000);
        assertLedgerMatchesBalance(user);
    }

    @Test
    void concurrentCashOutsAndCheckoutsNeverOverdraw() throws Exception {
        long user = user(10_000);
        long admin = admin();
        var results = race(10, index -> index % 2 == 0
                ? () -> wallet.cashOut(admin, user, 3_000, "Store A", key())
                : () -> wallet.spendForSession(user, 3_000, VnpayPaymentFixtures.session(jdbc, user)));
        assertThat(results.stream().filter(r -> r == null).count()).isEqualTo(3);
        assertThat(wallet.balance(user)).isEqualTo(1_000);
        assertThat(jdbc.queryForObject("SELECT min(balance_after) FROM point_ledger WHERE user_id=?", Long.class, user))
                .isGreaterThanOrEqualTo(0);
        assertLedgerMatchesBalance(user);
    }

    @Test
    void concurrentRetriesOfOneCashOutApplyOnce() throws Exception {
        long user = user(10_000);
        long admin = admin();
        String key = key();
        var results = race(6, index -> () -> wallet.cashOut(admin, user, 4_000, "Store A", key));
        assertThat(results).containsOnlyNulls();
        assertThat(wallet.balance(user)).isEqualTo(6_000);
        assertThat(rows(user)).isEqualTo(2);
        assertLedgerMatchesBalance(user);
    }

    @Test
    void concurrentCreditsOfOneSourceApplyOnce() throws Exception {
        long user = user(0);
        long session = VnpayPaymentFixtures.session(jdbc, user);
        var results = race(6, index -> () -> wallet.creditPayment(user, 25_000, session));
        assertThat(results).containsOnlyNulls();
        assertThat(wallet.balance(user)).isEqualTo(25_000);
        assertLedgerMatchesBalance(user);
    }

    private interface Call { void run(); }
    private interface Factory { Call make(int index); }

    /** Runs the calls together behind a latch and returns each failure, or null for a success. */
    private ArrayList<Throwable> race(int count, Factory factory) throws Exception {
        var ready = new CountDownLatch(count);
        var go = new CountDownLatch(1);
        var results = new ArrayList<Throwable>();
        try (var pool = Executors.newFixedThreadPool(count)) {
            var futures = new ArrayList<java.util.concurrent.Future<Throwable>>();
            for (int i = 0; i < count; i++) {
                Call call = factory.make(i);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try { call.run(); return null; } catch (Throwable failure) { return failure; }
                }));
            }
            ready.await();
            go.countDown();
            for (var future : futures) results.add(future.get(30, java.util.concurrent.TimeUnit.SECONDS));
        }
        return results;
    }

    private long user(long points) {
        long id = users.createVerifiedAccount("points-" + UUID.randomUUID() + "@example.test",
                passwords.encode("Password 123"), Instant.now());
        if (points > 0) wallet.creditPayment(id, points, VnpayPaymentFixtures.session(jdbc, id));
        return id;
    }

    private long admin() {
        return users.createVerifiedAccount("points-admin-" + UUID.randomUUID() + "@example.test",
                passwords.encode("Password 123"), Instant.now());
    }

    private static String key() { return "key-" + UUID.randomUUID(); }

    /** Ledger rows for the user, including the one seed credit that {@link #user(long)} writes when it funds the account. */
    private long rows(long user) {
        return jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE user_id=?", Long.class, user);
    }

    private void assertLedgerMatchesBalance(long user) {
        assertThat(jdbc.queryForObject("SELECT coalesce(sum(amount),0) FROM point_ledger WHERE user_id=?", Long.class, user))
                .isEqualTo(wallet.balance(user));
    }

    private void insert(long user, String type, long amount, long after, Object order, Object session, Object admin,
            Object note, Object key) {
        jdbc.execute("INSERT INTO point_ledger(user_id,entry_type,amount,balance_after,order_id,payment_session_id,"
                + "admin_id,note,idempotency_key,created_at) VALUES (" + user + ",'" + type + "'," + amount + ","
                + after + "," + order + "," + session + "," + admin + "," + note + "," + key + ",now())");
    }
}
