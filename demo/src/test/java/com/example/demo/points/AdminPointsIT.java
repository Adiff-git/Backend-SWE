package com.example.demo.points;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.fixture.checkout.VnpayPaymentFixtures;
import com.example.demo.points.service.PointWalletService;
import com.example.demo.user.integration.PostgresTestSupport;
import com.example.demo.user.service.UserService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** V22 over HTTP, plus the buyer's balance and ledger views. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///admin_points_http",
        "spring.datasource.hikari.maximum-pool-size=12"
})
class AdminPointsIT extends PostgresTestSupport {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserService users;
    @Autowired PasswordEncoder passwords;
    @Autowired JsonMapper json;
    @Autowired PointWalletService wallet;
    private final HttpClient http = HttpClient.newHttpClient();
    private final AtomicInteger sessions = new AtomicInteger(5000);

    @AfterEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
    }

    @Test
    void adminViewsBalanceAndLedgerWithActingAdmin() throws Exception {
        var admin = actor(true);
        var buyer = actor(false);
        fund(buyer, 50_000);
        post(path(buyer) + "/cash-out", admin, key(), body(20_000, "Store A, received by the customer"), 200);

        var view = get(path(buyer), admin, 200);
        assertThat(view.path("balanceVnd").asLong()).isEqualTo(30_000);
        assertThat(view.path("ledger").path("totalElements").asLong()).isEqualTo(2);
        var newest = view.path("ledger").path("items").get(0);
        assertThat(newest.path("type").asString()).isEqualTo("CASH_OUT");
        assertThat(newest.path("amountVnd").asLong()).isEqualTo(-20_000);
        assertThat(newest.path("balanceAfterVnd").asLong()).isEqualTo(30_000);
        assertThat(newest.path("adminId").asLong()).isEqualTo(admin.id());
        assertThat(newest.path("note").asString()).isEqualTo("Store A, received by the customer");
        assertThat(get(path(buyer) + "?size=1&page=1", admin, 200).path("ledger").path("items").get(0)
                .path("type").asString()).isEqualTo("PAYMENT_CREDIT");
        get("/api/admin/users/9223372036854775807/points", admin, 404);
        get("/api/admin/users/abc/points", admin, 400);
        get(path(buyer) + "?size=0", admin, 400);
    }

    @Test
    void cashOutValidatesTheRequestAndNeverOverdraws() throws Exception {
        var admin = actor(true);
        var buyer = actor(false);
        fund(buyer, 10_000);
        String url = path(buyer) + "/cash-out";
        post(url, admin, null, body(1_000, "Store A"), 400);
        post(url, admin, "short", body(1_000, "Store A"), 400);
        post(url, admin, key(), "{\"amountVnd\":1000}", 400);
        post(url, admin, key(), "{\"amountVnd\":1000,\"note\":\"x\",\"extra\":1}", 400);
        post(url, admin, key(), "{\"amountVnd\":\"1000\",\"note\":\"x\"}", 400);
        post(url, admin, key(), "{\"amountVnd\":1000.5,\"note\":\"x\"}", 400);
        post(url, admin, key(), "{\"amountVnd\":1000,\"note\":null}", 400);
        post(url, admin, key(), body(1_000, "   "), 422);
        post(url, admin, key(), body(1_000, ""), 422);
        post(url, admin, key(), body(1_000, "n".repeat(501)), 422);
        post(url, admin, key(), body(0, "Store A"), 422);
        post(url, admin, key(), body(-5, "Store A"), 422);
        var overdraw = post(url, admin, key(), body(10_001, "Store A"), 409);
        assertThat(overdraw.path("code").asString()).isEqualTo("INSUFFICIENT_POINTS");
        post(path(UUID.randomUUID().hashCode() & 0xfffffff) + "/cash-out", admin, key(), body(1, "x"), 404);
        post(url, admin, key(), body(10_000, "n".repeat(500)), 200);
        assertThat(balance(buyer)).isZero();
    }

    @Test
    void sameKeyReplaysTheRecordedEntryAndADifferentBodyConflicts() throws Exception {
        var admin = actor(true);
        var other = actor(true);
        var buyer = actor(false);
        fund(buyer, 30_000);
        String url = path(buyer) + "/cash-out", key = key();
        var first = post(url, admin, key, body(10_000, "Store A, John"), 200);
        var replay = post(url, admin, key, body(10_000, "Store A, John"), 200);
        assertThat(replay.path("id").asLong()).isEqualTo(first.path("id").asLong());
        assertThat(balance(buyer)).isEqualTo(20_000);
        assertThat(post(url, admin, key, body(9_000, "Store A, John"), 409).path("code").asString())
                .isEqualTo("IDEMPOTENCY_KEY_CONFLICT");
        post(url, admin, key, body(10_000, "Another store"), 409);
        // The key belongs to the acting admin.
        post(url, other, key, body(10_000, "Store A, John"), 200);
        assertThat(balance(buyer)).isEqualTo(10_000);
    }

    @Test
    void noEndpointAddsPointsAndAccessIsAdminOnly() throws Exception {
        var admin = actor(true);
        var buyer = actor(false);
        fund(buyer, 1_000);
        post(path(buyer) + "/adjust", admin, key(), "{\"amountVnd\":5000,\"note\":\"gift\"}", 404);
        post(path(buyer) + "/add", admin, key(), "{\"amountVnd\":5000,\"note\":\"gift\"}", 404);
        assertThat(send("PUT", path(buyer), admin.token(), "{}", key()).statusCode()).isIn(404, 405);
        assertThat(balance(buyer)).isEqualTo(1_000);
        for (var actor : List.of(buyer)) {
            get(path(buyer), actor, 403);
            post(path(buyer) + "/cash-out", actor, key(), body(100, "x"), 403);
        }
        assertThat(send("GET", path(buyer), null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("POST", path(buyer) + "/cash-out", null, body(100, "x"), key()).statusCode()).isEqualTo(401);
        assertThat(balance(buyer)).isEqualTo(1_000);
    }

    @Test
    void concurrentCashOutsThatTogetherExceedTheBalanceLetOneWin() throws Exception {
        var admin = actor(true);
        var buyer = actor(false);
        fund(buyer, 10_000);
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = List.of(0, 1).stream().map(i -> pool.submit(() -> {
                ready.countDown();
                go.await();
                return send("POST", path(buyer) + "/cash-out", admin.token(), body(6_000, "Store " + i), key())
                        .statusCode();
            })).toList();
            ready.await();
            go.countDown();
            var codes = futures.stream().map(f -> {
                try { return f.get(); } catch (Exception failure) { throw new IllegalStateException(failure); }
            }).sorted().toList();
            assertThat(codes).containsExactly(200, 409);
        }
        assertThat(balance(buyer)).isEqualTo(4_000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE entry_type='CASH_OUT'", Long.class))
                .isEqualTo(1);
    }

    @Test
    void buyerSeesOnlyTheirOwnBalanceAndLedgerWithoutAdminIdentity() throws Exception {
        var admin = actor(true);
        var buyer = actor(false);
        var neighbour = actor(false);
        fund(buyer, 40_000);
        fund(neighbour, 99_000);
        post(path(buyer) + "/cash-out", admin, key(), body(15_000, "Store A"), 200);

        var balance = get("/api/me/points", buyer, 200);
        assertThat(balance.path("balanceVnd").asLong()).isEqualTo(25_000);
        var ledger = get("/api/me/points/ledger", buyer, 200);
        assertThat(ledger.path("totalElements").asLong()).isEqualTo(2);
        var newest = ledger.path("items").get(0);
        assertThat(newest.path("type").asString()).isEqualTo("CASH_OUT");
        assertThat(newest.path("amountVnd").asLong()).isEqualTo(-15_000);
        assertThat(newest.path("balanceAfterVnd").asLong()).isEqualTo(25_000);
        assertThat(newest.path("reason").asString()).isEqualTo("Store A");
        assertThat(newest.has("adminId")).isFalse();
        assertThat(newest.has("id")).isFalse();
        assertThat(ledger.path("items").get(1).path("paymentId").isNumber()).isTrue();
        assertThat(get("/api/me/points/ledger?size=1", buyer, 200).path("items").size()).isEqualTo(1);
        assertThat(get("/api/me/points", neighbour, 200).path("balanceVnd").asLong()).isEqualTo(99_000);
        get("/api/me/points/ledger?size=101", buyer, 400);
        get("/api/me/points?x=1", buyer, 400);
        assertThat(send("GET", "/api/me/points", null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/api/me/points", null, null, null).headers().firstValue("Cache-Control"))
                .contains("private, no-store");
        assertThat(send("GET", "/api/me/points/ledger", null, null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void adminViewReadsConsistentBalanceAndLedgerSnapshotUnderConcurrentWrites() throws Exception {
        var admin = actor(true);
        var buyer = actor(false);
        var emptyView = get(path(buyer), admin, 200);
        assertThat(emptyView.path("balanceVnd").asLong()).isZero();
        assertThat(emptyView.path("ledger").path("items").isEmpty()).isTrue();

        fund(buyer, 100_000);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var writer = pool.submit(() -> {
                for (int i = 0; i < 20; i++) {
                    post(path(buyer) + "/cash-out", admin, key(), body(1_000, "Concurrent " + i), 200);
                }
                return null;
            });
            var readers = List.of(0, 1, 2).stream().map(r -> pool.submit(() -> {
                for (int i = 0; i < 20; i++) {
                    var view = get(path(buyer), admin, 200);
                    long observedBalance = view.path("balanceVnd").asLong();
                    var items = view.path("ledger").path("items");
                    assertThat(items.isEmpty()).isFalse();
                    assertThat(observedBalance).isEqualTo(items.get(0).path("balanceAfterVnd").asLong());
                }
                return null;
            })).toList();
            writer.get();
            for (var reader : readers) reader.get();
        }
    }

    private void fund(Actor actor, long amount) {
        wallet.creditPayment(actor.id(), amount, VnpayPaymentFixtures.session(jdbc, actor.id()));
    }

    private long balance(Actor actor) {
        return jdbc.queryForObject("SELECT points FROM users WHERE id=?", Long.class, actor.id());
    }

    private static String path(Actor actor) { return path(actor.id()); }
    private static String path(long id) { return "/api/admin/users/" + id + "/points"; }
    private static String key() { return "key-" + UUID.randomUUID(); }

    private String body(long amount, String note) throws Exception {
        return json.writeValueAsString(Map.of("amountVnd", amount, "note", note));
    }

    private Actor actor(boolean elevated) throws Exception {
        String name = "points-http-" + UUID.randomUUID();
        long id = users.createVerifiedAccount(name + "@example.test", passwords.encode("Password 123"), Instant.now());
        if (elevated) {
            jdbc.update("INSERT INTO roles(name) VALUES ('ADMIN') ON CONFLICT(name) DO NOTHING");
            jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='ADMIN'", id);
        }
        var response = send("POST", "/api/auth/login", null,
                json.writeValueAsString(Map.of("identifier", name, "password", "Password 123")), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return new Actor(id, response.headers().firstValue("Authorization").orElseThrow());
    }

    private JsonNode get(String path, Actor actor, int expected) throws Exception {
        var response = send("GET", path, actor.token(), null, null);
        assertThat(response.statusCode()).as("GET %s: %s", path, response.body()).isEqualTo(expected);
        assertThat(response.headers().firstValue("Cache-Control")).contains("private, no-store");
        return response.body().isEmpty() ? null : json.readTree(response.body());
    }

    private JsonNode post(String path, Actor actor, String key, String body, int expected) throws Exception {
        var response = send("POST", path, actor.token(), body, key);
        assertThat(response.statusCode()).as("POST %s: %s", path, response.body()).isEqualTo(expected);
        assertThat(response.headers().firstValue("Cache-Control")).contains("private, no-store");
        return response.body().isEmpty() ? null : json.readTree(response.body());
    }

    private HttpResponse<String> send(String method, String path, String token, String body, String key) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(15));
        if (token != null) request.header("Authorization", token);
        if (key != null) request.header("Idempotency-Key", key);
        if (body != null) request.header("Content-Type", "application/json");
        return http.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Actor(long id, String token) {}
}
