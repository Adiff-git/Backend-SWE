package com.example.demo.order.controller.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.fixture.order.OrderFixtures;
import com.example.demo.order.entity.Order;
import com.example.demo.order.entity.OrderStatus;
import com.example.demo.user.integration.PostgresTestSupport;
import com.example.demo.user.service.UserService;
import jakarta.persistence.EntityManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///admin_order_http")
class AdminOrderApiIT extends PostgresTestSupport {
    private static final String BASE = "/api/admin/orders";
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entities;
    @Autowired TransactionTemplate transactions;
    @Autowired UserService users;
    @Autowired PasswordEncoder passwords;
    @Autowired JsonMapper json;
    @Autowired JwtEncoder encoder;
    @Autowired JwtDecoder decoder;
    private final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void clean() {
        jdbc.execute("TRUNCATE users CASCADE");
    }

    @Test
    void list_shouldPageDeterministicallyAndCombineFilters() throws Exception {
        Actor admin = actor(true);
        Actor first = actor(false);
        Actor second = actor(false);
        Order a = order(first, OrderStatus.PENDING);
        Order b = order(second, OrderStatus.PENDING);
        order(second, OrderStatus.CANCELLED);
        String filtered = BASE + "?status=PENDING&from=2026-01-01T00:00:00Z&to=2026-01-02T00:00:00Z&size=1";
        JsonNode page = get(filtered, admin);
        assertThat(page.path("totalElements").asLong()).isEqualTo(2);
        assertThat(page.path("totalPages").asLong()).isEqualTo(2);
        assertThat(page.path("items").get(0).path("id").asLong()).isEqualTo(b.getId());
        assertThat(get(filtered + "&page=1", admin).path("items").get(0).path("id").asLong()).isEqualTo(a.getId());
        assertThat(get(filtered + "&sort=oldest", admin).path("items").get(0).path("id").asLong()).isEqualTo(a.getId());
        JsonNode empty = get(filtered + "&page=8", admin);
        assertThat(empty.path("items").isEmpty()).isTrue();
        assertThat(empty.path("totalElements").asLong()).isEqualTo(2);
        var found = get(BASE + "?orderNumber=" + b.getOrderNumber(), admin).path("items").get(0);
        assertThat(found.path("customer").path("id").asLong()).isEqualTo(second.id());
        assertThat(found.path("payableTotal").path("amount").asInt()).isEqualTo(90);
        assertThat(get(BASE + "?to=2026-01-01T00:00:00Z", admin).path("totalElements").asLong()).isZero();
        call("GET", BASE + "?from=2026-01-02T00:00:00Z&to=2026-01-01T00:00:00Z", admin.token(), null, 400);
    }

    @Test
    void detailAndProcess_shouldReturnSnapshotsAndKeepFirstAudit() throws Exception {
        Actor admin = actor(true);
        Actor buyer = actor(false);
        Order order = order(buyer, OrderStatus.CONFIRMED);
        String detail = BASE + "/" + order.getId();
        JsonNode before = get(detail, admin);
        assertThat(before.path("customer").path("id").asLong()).isEqualTo(buyer.id());
        assertThat(before.path("order").path("deliveryAddressSnapshot").asString()).isEqualTo("Historical address");
        var item = before.path("order").path("items").get(0);
        assertThat(item.path("productNameSnapshot").asString()).isEqualTo("Historical product");
        assertThat(item.path("variantOptionsSnapshot").path("color").asString()).isEqualTo("Blue");
        assertThat(item.path("unitPriceSnapshot").path("amount").asInt()).isEqualTo(50);
        assertThat(before.path("customer").has("email")).isFalse();
        call("PATCH", detail + "/status", admin.token(), "{\"status\":\"COMPLETED\"}", 409);
        call("PATCH", detail + "/status", admin.token(), "{\"status\":\"CANCELLED\",\"reason\":\" first \"}", 204);
        call("PATCH", detail + "/status", admin.token(), "{\"status\":\"CANCELLED\",\"reason\":\"second\"}", 204);
        JsonNode after = get(detail, admin);
        assertThat(after.path("transitions").size()).isOne();
        assertThat(after.path("transitions").get(0).path("actorUserId").asLong()).isEqualTo(admin.id());
        assertThat(after.path("order").path("cancellationReason").asString()).isEqualTo("first");
        assertThat(get("/api/me/orders/" + order.getId(), buyer).path("status").asString()).isEqualTo("CANCELLED");
        call("GET", BASE + "/9223372036854775807", admin.token(), null, 404);
        call("PATCH", BASE + "/9223372036854775807/status", admin.token(), "{\"status\":\"CANCELLED\"}", 404);
        call("PATCH", detail + "/status", admin.token(), "{\"status\":\"FAILED\"}", 400);
        var badMedia = send("PATCH", detail + "/status", admin.token(), "bad", "text/plain");
        assertThat(badMedia.statusCode()).isEqualTo(415);
    }

    @Test
    void endpoints_shouldRequireCurrentActiveAdminSession() throws Exception {
        Actor admin = actor(true);
        Actor buyer = actor(false);
        String detail = BASE + "/" + order(buyer, OrderStatus.PENDING).getId();
        String status = detail + "/status";
        assertAccess(detail, status, null, 401);
        assertAccess(detail, status, buyer.token(), 403);
        var valid = decoder.decode(admin.token().substring("Bearer ".length()));
        var claims = JwtClaimsSet.builder().claims(existing -> existing.putAll(valid.getClaims()))
                .issuedAt(Instant.now().minusSeconds(600)).expiresAt(Instant.now().minusSeconds(300)).build();
        String expired = "Bearer " + encoder.encode(
                JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        assertAccess(detail, status, expired, 401);
        jdbc.update("UPDATE users SET account_status='INACTIVE' WHERE id=?", admin.id());
        assertAccess(detail, status, admin.token(), 401);
        jdbc.update("UPDATE users SET account_status='ACTIVE' WHERE id=?", admin.id());
        assertThat(get(detail, admin).path("order").path("status").asString()).isEqualTo("PENDING");
        jdbc.update("UPDATE authentication_sessions SET revoked_at=now(),revocation_reason='LOGOUT' WHERE user_id=?", admin.id());
        assertAccess(detail, status, admin.token(), 401);
    }

    private void assertAccess(String detail, String status, String token, int expected) throws Exception {
        call("GET", BASE, token, null, expected);
        call("GET", detail, token, null, expected);
        call("PATCH", status, token, "{\"status\":\"CANCELLED\"}", expected);
    }

    private Order order(Actor actor, OrderStatus status) {
        return transactions.execute(tx -> OrderFixtures.persist(entities, actor.id(), status, 1));
    }

    private Actor actor(boolean elevated) throws Exception {
        String name = "admin-order-" + UUID.randomUUID();
        long id = users.createVerifiedAccount(name + "@example.test", passwords.encode("Password 123"), Instant.now());
        if (elevated) {
            jdbc.update("INSERT INTO roles(name) VALUES ('ADMIN') ON CONFLICT(name) DO NOTHING");
            jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='ADMIN'", id);
        }
        var response = call("POST", "/api/auth/login", null,
                json.writeValueAsString(Map.of("identifier", name, "password", "Password 123")), 200);
        return new Actor(id, response.headers().firstValue("Authorization").orElseThrow());
    }

    private JsonNode get(String path, Actor actor) throws Exception {
        var response = call("GET", path, actor.token(), null, 200);
        assertThat(response.headers().firstValue("Cache-Control")).contains("private, no-store");
        return json.readTree(response.body());
    }

    private HttpResponse<String> call(String method, String path, String token, String body, int expected) throws Exception {
        var response = send(method, path, token, body, "application/json");
        assertThat(response.statusCode()).as("%s %s: %s", method, path, response.body()).isEqualTo(expected);
        return response;
    }

    private HttpResponse<String> send(String method, String path, String token, String body, String contentType) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(15));
        if (token != null) request.header("Authorization", token);
        if (body != null) request.header("Content-Type", contentType);
        return http.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Actor(long id, String token) {}
}
