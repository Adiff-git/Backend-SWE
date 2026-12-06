package com.example.demo.user.controller.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.service.CheckoutService;
import com.example.demo.common.identity.IdentityUnavailableException;
import com.example.demo.catalog.entity.ProductStatus;
import com.example.demo.fixture.inventory.AdminInventoryFixtures;
import com.example.demo.fixture.inventory.InventoryFixtures;
import com.example.demo.fixture.review.ReviewFixtures;
import jakarta.persistence.EntityManager;
import com.example.demo.user.dto.request.CustomerSuspension;
import com.example.demo.user.dto.request.CustomerReactivation;
import com.example.demo.user.integration.PostgresTestSupport;
import com.example.demo.user.service.AdminCustomerService;
import com.example.demo.user.service.UserService;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///admin_customer_http",
    "spring.datasource.hikari.maximum-pool-size=6"
})
class AdminCustomerApiIT extends PostgresTestSupport {
    private static final String BASE = "/api/admin/customers";
    private static final String COMMAND = """
            {"status":"SUSPENDED","reason":" Policy review ","internalNote":" Internal case 781 "}
            """;
    @Autowired MockMvc mvc;
    @Autowired EntityManager entities;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired UserService users;
    @Autowired AdminCustomerService adminCustomers;
    @Autowired CheckoutService checkout;
    @Autowired PasswordEncoder passwords;
    @Autowired JwtDecoder decoder;
    @Autowired JwtEncoder encoder;
    @Autowired JsonMapper json;

    @AfterEach
    void clear() {
        InventoryFixtures.cleanRetainedInventory(jdbc);
        jdbc.update("DELETE FROM role_permissions WHERE permission_id IN (SELECT id FROM permissions WHERE name='ROLE_ADMIN')");
        jdbc.update("DELETE FROM permissions WHERE name='ROLE_ADMIN'");
    }

    @Test
    void listAndDetail_shouldFilterCustomersAndProjectOnlyAllowedFields() throws Exception {
        Actor admin = actor(true);
        Actor first = actor(false);
        Actor second = actor(false);
        Actor effectiveAdmin = actor(false);
        jdbc.update("INSERT INTO roles(name) VALUES ('CUSTOMER_AUDIT_ADMIN') ON CONFLICT DO NOTHING");
        jdbc.update("INSERT INTO permissions(name) VALUES ('ROLE_ADMIN') ON CONFLICT DO NOTHING");
        jdbc.update("""
                INSERT INTO role_permissions(role_id,permission_id)
                SELECT r.id,p.id FROM roles r CROSS JOIN permissions p
                WHERE r.name='CUSTOMER_AUDIT_ADMIN' AND p.name='ROLE_ADMIN' ON CONFLICT DO NOTHING
                """);
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?, id FROM roles WHERE name='CUSTOMER_AUDIT_ADMIN'", effectiveAdmin.id());
        jdbc.update("UPDATE users SET joined_at='2026-01-01T00:00:00Z' WHERE id IN (?,?)", first.id(), second.id());
        jdbc.update("UPDATE users SET display_name='Buyer', phone_number='0123456789' WHERE id=?", first.id());

        var filtered = "/api/admin/customers?status=ACTIVE&from=2026-01-01T00:00:00Z&size=1";
        mvc.perform(bearer(get(filtered), admin)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.items[0].id").value(second.id())).andExpect(jsonPath("$.totalElements").value(2));
        mvc.perform(bearer(get(filtered + "&sort=oldest"), admin)).andExpect(jsonPath("$.items[0].id").value(first.id()));
        mvc.perform(bearer(get(filtered + "&page=9"), admin)).andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.totalPages").value(2));
        mvc.perform(bearer(get(BASE).param("email", first.email().toUpperCase(java.util.Locale.ROOT))
                .param("phone", "0123456789").param("displayName", "Buyer"), admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(first.id()))
                .andExpect(jsonPath("$.items[0].phoneNumber").doesNotExist());
        mvc.perform(bearer(get(BASE + "/" + first.id()), admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.phoneNumber").value("0123456789"))
                .andExpect(jsonPath("$.password").doesNotExist()).andExpect(jsonPath("$.dateOfBirth").doesNotExist())
                .andExpect(jsonPath("$.addresses").doesNotExist()).andExpect(jsonPath("$.orders").doesNotExist());
        for (long protectedId : new long[] {admin.id(), effectiveAdmin.id(), Long.MAX_VALUE}) {
            mvc.perform(bearer(get(BASE + "/" + protectedId), admin)).andExpect(status().isNotFound());
            mvc.perform(bearer(command(protectedId), admin)).andExpect(status().isNotFound());
            mvc.perform(bearer(reactivation(protectedId, "PROTECTED"), admin)).andExpect(status().isNotFound());
        }
        mvc.perform(bearer(get(BASE + "?size=1000"), admin)).andExpect(status().isBadRequest());
        for (String protectedState : new String[] {"INACTIVE", "BANNED"}) {
            jdbc.update("UPDATE users SET account_status=? WHERE id=?", protectedState, first.id());
            mvc.perform(bearer(command(first.id()), admin)).andExpect(status().isConflict());
            mvc.perform(bearer(reactivation(first.id(), "PROTECTED"), admin)).andExpect(status().isConflict());
        }
        mvc.perform(bearer(patch(BASE + "/" + first.id() + "/status").contentType("text/plain")
                .content(COMMAND), admin)).andExpect(status().isUnsupportedMediaType());
        assertThat(jdbc.queryForList("SELECT * FROM admin_customer_suspensions")).isEmpty();
    }

    @Test
    void routes_shouldRequireCurrentActiveAdministrator() throws Exception {
        Actor admin = actor(true);
        Actor buyer = actor(false);
        assertPolicy(buyer.id(), null, 401);
        assertPolicy(buyer.id(), buyer.token(), 403);
        var valid = decoder.decode(admin.token().substring(7));
        var claims = JwtClaimsSet.builder().claims(m -> m.putAll(valid.getClaims()))
                .issuedAt(Instant.now().minusSeconds(600)).expiresAt(Instant.now().minusSeconds(300)).build();
        String expired = "Bearer " + encoder.encode(
                JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        assertPolicy(buyer.id(), expired, 401);
        for (String state : new String[] {"INACTIVE", "SUSPENDED", "BANNED"}) {
            jdbc.update("UPDATE users SET account_status=? WHERE id=?", state, admin.id());
            assertPolicy(buyer.id(), admin.token(), 401);
        }
        jdbc.update("UPDATE users SET account_status='ACTIVE' WHERE id=?", admin.id());
        mvc.perform(bearer(get(BASE), admin)).andExpect(status().isOk());
        jdbc.update("UPDATE authentication_sessions SET revoked_at=now(),revocation_reason='LOGOUT' WHERE user_id=?", admin.id());
        assertPolicy(buyer.id(), admin.token(), 401);
    }

    @Test
    void suspend_shouldRevokeSessionsAndPreserveHistoricalRecordsAndFirstAudit() throws Exception {
        Actor admin = actor(true);
        Actor buyer = actor(false);
        UUID variant = AdminInventoryFixtures.variant(jdbc, transactions, ProductStatus.DRAFT, true);
        InventoryFixtures.supplyStock(jdbc, variant, 10);
        long balance = jdbc.queryForObject("SELECT id FROM inventory_balances WHERE original_variant_id=?", Long.class, variant);
        long orderId = transactions.execute(tx -> {
            long id = InventoryFixtures.order(jdbc, buyer.id(), true, variant, 3);
            long item = jdbc.queryForObject("SELECT id FROM order_items WHERE order_id=?", Long.class, id);
            InventoryFixtures.activeReservation(jdbc, id, item, balance, variant, 3);
            jdbc.update("UPDATE inventory_balances SET reserved=3 WHERE id=?", balance);
            return id;
        });
        UUID product = jdbc.queryForObject("SELECT product_id FROM product_variants WHERE id=?", UUID.class, variant);
        long reviewItem = transactions.execute(tx -> ReviewFixtures.additionalItem(entities, buyer.id(), product));
        jdbc.update("""
                INSERT INTO product_reviews(order_item_id,author_id,product_id,rating,created_at,updated_at)
                VALUES (?,?,?,5,now(),now())
                """, reviewItem, buyer.id(), product);
        var reservationBefore = jdbc.queryForMap("SELECT * FROM inventory_reservations WHERE order_id=?", orderId);
        var balanceBefore = jdbc.queryForMap("SELECT * FROM inventory_balances WHERE id=?", balance);
        var reviewBefore = jdbc.queryForMap("SELECT * FROM product_reviews WHERE order_item_id=?", reviewItem);
        var profileBefore = jdbc.queryForMap("SELECT id,username,display_name,email,phone_number,password,joined_at FROM users WHERE id=?", buyer.id());
        jdbc.update("INSERT INTO carts(user_id) VALUES (?)", buyer.id());
        var orderBefore = jdbc.queryForMap("SELECT * FROM orders WHERE id=?", orderId);
        var itemsBefore = jdbc.queryForList("SELECT * FROM order_items WHERE order_id=?", orderId);
        var cartBefore = jdbc.queryForMap("SELECT * FROM carts WHERE user_id=?", buyer.id());

        mvc.perform(bearer(command(buyer.id()), admin)).andExpect(status().isNoContent());
        assertThat(jdbc.queryForMap("SELECT * FROM admin_customer_suspensions WHERE customer_id=?", buyer.id()))
                .containsEntry("actor_user_id", admin.id()).containsEntry("reason", "Policy review")
                .containsEntry("internal_note", "Internal case 781");
        mvc.perform(bearer(patch(BASE + "/" + buyer.id() + "/status").contentType("application/json")
                .content(COMMAND.replace("Policy review", "Changed")), admin)).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT reason FROM admin_customer_suspensions WHERE customer_id=?", String.class, buyer.id()))
                .isEqualTo("Policy review");

        mvc.perform(bearer(get("/api/me/orders/" + orderId), buyer)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").contentType("application/json")
                .content(json.writeValueAsString(Map.of("refreshToken", buyer.refresh())))).andExpect(status().isUnauthorized());
        mvc.perform(login(buyer.email())).andExpect(status().isUnauthorized());
        assertThatThrownBy(() -> checkout.checkout(buyer.id(), "Suspended_checkout_123", new CheckoutRequest(1L, 1L, null)))
                .isInstanceOf(IdentityUnavailableException.class);
        assertThat(jdbc.queryForObject("SELECT revocation_reason FROM authentication_sessions WHERE user_id=?", String.class, buyer.id()))
                .isEqualTo("ACCOUNT_SUSPENDED");
        var oldSession = jdbc.queryForMap("SELECT * FROM authentication_sessions WHERE user_id=?", buyer.id());
        var suspension = jdbc.queryForMap("SELECT * FROM admin_customer_suspensions WHERE customer_id=?", buyer.id());

        mvc.perform(bearer(reactivation(buyer.id(), " CASE-781 "), admin)).andExpect(status().isNoContent());
        mvc.perform(bearer(get(BASE + "/" + buyer.id()), admin)).andExpect(jsonPath("$.status").value("ACTIVE"));
        assertThat(jdbc.queryForMap("SELECT * FROM admin_customer_reactivations WHERE customer_id=?", buyer.id()))
                .containsEntry("actor_user_id", admin.id()).containsEntry("previous_status", "SUSPENDED")
                .containsEntry("new_status", "ACTIVE").containsEntry("verification_case_reference", "CASE-781")
                .containsKey("reactivated_at");
        assertThat(jdbc.queryForMap("SELECT * FROM admin_customer_suspensions WHERE customer_id=?", buyer.id())).isEqualTo(suspension);
        assertThat(jdbc.queryForMap("SELECT * FROM authentication_sessions WHERE user_id=?", buyer.id())).isEqualTo(oldSession);
        mvc.perform(bearer(get("/api/me/orders/" + orderId), buyer)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").contentType("application/json")
                .content(json.writeValueAsString(Map.of("refreshToken", buyer.refresh())))).andExpect(status().isUnauthorized());
        var newToken = mvc.perform(login(buyer.email())).andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Authorization");
        assertThat(decoder.decode(newToken.substring(7)).getClaimAsString("sid")).isNotEqualTo(oldSession.get("id").toString());
        mvc.perform(get("/api/me/orders/" + orderId).header("Authorization", newToken)).andExpect(status().isOk());
        assertThat(jdbc.queryForMap("SELECT * FROM orders WHERE id=?", orderId)).isEqualTo(orderBefore);
        assertThat(jdbc.queryForList("SELECT * FROM order_items WHERE order_id=?", orderId)).isEqualTo(itemsBefore);
        assertThat(jdbc.queryForMap("SELECT * FROM carts WHERE user_id=?", buyer.id())).isEqualTo(cartBefore);
        assertThat(jdbc.queryForMap("SELECT * FROM inventory_reservations WHERE order_id=?", orderId)).isEqualTo(reservationBefore);
        assertThat(jdbc.queryForMap("SELECT * FROM inventory_balances WHERE id=?", balance)).isEqualTo(balanceBefore);
        assertThat(jdbc.queryForMap("SELECT * FROM product_reviews WHERE order_item_id=?", reviewItem)).isEqualTo(reviewBefore);
        assertThat(jdbc.queryForMap("SELECT id,username,display_name,email,phone_number,password,joined_at FROM users WHERE id=?", buyer.id())).isEqualTo(profileBefore);
    }

    @Test
    void suspend_shouldRollBackAccountAndSessions_whenAuditCommitFails() throws Exception {
        Actor admin = actor(true);
        Actor buyer = actor(false);
        jdbc.execute("""
                CREATE FUNCTION reject_customer_suspension() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'Injected audit failure'; END $$
                """);
        jdbc.execute("""
                CREATE CONSTRAINT TRIGGER customer_suspension_failure AFTER INSERT ON admin_customer_suspensions
                DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_customer_suspension()
                """);
        try {
            assertThatThrownBy(() -> adminCustomers.suspend(admin.id(), buyer.id(), new CustomerSuspension("Reason", "Note")))
                    .hasStackTraceContaining("Injected audit failure");
            assertThat(jdbc.queryForObject("SELECT account_status FROM users WHERE id=?", String.class, buyer.id())).isEqualTo("ACTIVE");
            assertThat(jdbc.queryForList("SELECT * FROM admin_customer_suspensions")).isEmpty();
            mvc.perform(bearer(get("/api/me"), buyer)).andExpect(status().isOk());
        } finally {
            jdbc.execute("DROP TRIGGER customer_suspension_failure ON admin_customer_suspensions");
            jdbc.execute("DROP FUNCTION reject_customer_suspension()");
        }
    }

    @Test
    void suspend_shouldFenceConcurrentLoginRefreshAndOtherAdmin() throws Exception {
        Actor admin = actor(true);
        Actor otherAdmin = actor(true);
        Actor buyer = actor(false);
        try (var workers = Executors.newFixedThreadPool(4)) {
            var pending = transactions.execute(tx -> {
                adminCustomers.suspend(admin.id(), buyer.id(), new CustomerSuspension("Original", "Case 1"));
                var freshLogin = workers.submit(() -> mvc.perform(login(buyer.email())).andReturn().getResponse().getStatus());
                var refresh = workers.submit(() -> mvc.perform(post("/api/auth/refresh").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("refreshToken", buyer.refresh())))).andReturn().getResponse().getStatus());
                var duplicate = workers.submit(() -> adminCustomers.suspend(otherAdmin.id(), buyer.id(), new CustomerSuspension("Second", "Case 2")));
                var newCheckout = workers.submit(() -> assertThatThrownBy(() ->
                        checkout.checkout(buyer.id(), "Suspended_checkout_race", new CheckoutRequest(1L, 1L, null)))
                        .isInstanceOf(IdentityUnavailableException.class));
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(4)).until(() ->
                        jdbc.queryForObject("""
                                SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
                                AND wait_event_type='Lock' AND query ILIKE '%users%' AND query ILIKE '%for%update%'
                                """, Long.class) == 4);
                return java.util.List.of(freshLogin, refresh, duplicate, newCheckout);
            });
            assertThat(pending.get(0).get(10, TimeUnit.SECONDS)).isEqualTo(401);
            assertThat(pending.get(1).get(10, TimeUnit.SECONDS)).isEqualTo(401);
            pending.get(2).get(10, TimeUnit.SECONDS);
            pending.get(3).get(10, TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForList("SELECT reason FROM admin_customer_suspensions WHERE customer_id=?", String.class, buyer.id()))
                .containsExactly("Original");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM authentication_sessions WHERE user_id=? AND revoked_at IS NULL", Long.class, buyer.id())).isZero();
    }

    @Test
    void reactivate_shouldRejectReplayAcrossSuspensionCycles() throws Exception {
        Actor admin = actor(true);
        Actor buyer = actor(false);
        mvc.perform(bearer(command(buyer.id()), admin)).andExpect(status().isNoContent());
        mvc.perform(bearer(reactivation(buyer.id(), "CASE-1"), admin)).andExpect(status().isNoContent());
        mvc.perform(bearer(reactivation(buyer.id(), "CASE-1"), admin)).andExpect(status().isConflict());
        mvc.perform(bearer(command(buyer.id()), admin)).andExpect(status().isNoContent());
        mvc.perform(bearer(command(buyer.id()), admin)).andExpect(status().isNoContent());
        mvc.perform(bearer(reactivation(buyer.id(), "CASE-1"), admin)).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT account_status FROM users WHERE id=?", String.class, buyer.id())).isEqualTo("SUSPENDED");
        mvc.perform(bearer(reactivation(buyer.id(), "CASE-2"), admin)).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_customer_suspensions WHERE customer_id=?", Long.class,
                buyer.id())).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT verification_case_reference FROM admin_customer_reactivations WHERE customer_id=?",
                String.class, buyer.id())).containsExactlyInAnyOrder("CASE-1", "CASE-2");
    }

    @Test
    void reactivate_shouldRollBackLegacyRevocationAndAccountWhenAuditFails() throws Exception {
        Actor admin = actor(true);
        Actor buyer = actor(false);
        jdbc.update("UPDATE users SET account_status='SUSPENDED' WHERE id=?", buyer.id());
        var before = jdbc.queryForMap("SELECT * FROM authentication_sessions WHERE user_id=?", buyer.id());
        jdbc.execute("""
                CREATE FUNCTION reject_customer_reactivation() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'Injected reactivation failure'; END $$
                """);
        jdbc.execute("""
                CREATE CONSTRAINT TRIGGER customer_reactivation_failure AFTER INSERT ON admin_customer_reactivations
                DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_customer_reactivation()
                """);
        try {
            assertThatThrownBy(() -> adminCustomers.reactivate(admin.id(), buyer.id(), new CustomerReactivation(true, "CASE-ROLLBACK")))
                    .hasStackTraceContaining("Injected reactivation failure");
            assertThat(jdbc.queryForObject("SELECT account_status FROM users WHERE id=?", String.class, buyer.id())).isEqualTo("SUSPENDED");
            assertThat(jdbc.queryForList("SELECT * FROM admin_customer_reactivations")).isEmpty();
            assertThat(jdbc.queryForMap("SELECT * FROM authentication_sessions WHERE user_id=?", buyer.id())).isEqualTo(before);
        } finally {
            jdbc.execute("DROP TRIGGER customer_reactivation_failure ON admin_customer_reactivations");
            jdbc.execute("DROP FUNCTION reject_customer_reactivation()");
        }
        mvc.perform(bearer(reactivation(buyer.id(), "CASE-ROLLBACK"), admin)).andExpect(status().isNoContent());
        mvc.perform(bearer(get("/api/me"), buyer)).andExpect(status().isUnauthorized());
    }

    @Test
    void reactivate_shouldSerializeConcurrentAdministrators() throws Exception {
        Actor admin = actor(true);
        Actor other = actor(true);
        Actor buyer = actor(false);
        mvc.perform(bearer(command(buyer.id()), admin)).andExpect(status().isNoContent());
        try (var workers = Executors.newSingleThreadExecutor()) {
            var losingRequest = transactions.execute(tx -> {
                adminCustomers.reactivate(admin.id(), buyer.id(), new CustomerReactivation(true, "CASE-FIRST"));
                var pending = workers.submit(() -> mvc.perform(bearer(reactivation(buyer.id(), "CASE-SECOND"), other))
                        .andReturn().getResponse().getStatus());
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(4)).until(() ->
                        jdbc.queryForObject("""
                                SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
                                AND wait_event_type='Lock' AND query ILIKE '%users%' AND query ILIKE '%for%update%'
                                """, Long.class) == 1);
                return pending;
            });
            assertThat(losingRequest.get(10, TimeUnit.SECONDS)).isEqualTo(409);
        }
        assertThat(jdbc.queryForList("SELECT verification_case_reference FROM admin_customer_reactivations WHERE customer_id=?",
                String.class, buyer.id())).containsExactly("CASE-FIRST");
    }

    private MockHttpServletRequestBuilder reactivation(long id, String reference) {
        return patch(BASE + "/" + id + "/status").contentType("application/json")
                .content(json.writeValueAsString(Map.of("status", "ACTIVE",
                        "identityVerified", true, "verificationCaseReference", reference)));
    }

    private MockHttpServletRequestBuilder command(long id) {
        return patch(BASE + "/" + id + "/status").contentType("application/json").content(COMMAND);
    }

    private void assertPolicy(long id, String token, int expected) throws Exception {
        for (var request : new MockHttpServletRequestBuilder[] {get(BASE), get(BASE + "/" + id), command(id), reactivation(id, "CASE-1")}) {
            if (token != null) request.header("Authorization", token);
            mvc.perform(request).andExpect(status().is(expected));
        }
    }

    private MockHttpServletRequestBuilder login(String email) {
        return post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("identifier", email, "password", "Password 123")));
    }

    private Actor actor(boolean admin) throws Exception {
        String email = "customer-admin-" + UUID.randomUUID() + "@example.test";
        long id = users.createVerifiedAccount(email, passwords.encode("Password 123"), Instant.now());
        if (admin) {
            jdbc.update("INSERT INTO roles(name) VALUES ('ADMIN') ON CONFLICT DO NOTHING");
            jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='ADMIN'", id);
        }
        var response = mvc.perform(login(email)).andExpect(status().isOk()).andReturn().getResponse();
        return new Actor(id, email, response.getHeader("Authorization"), json.readTree(response.getContentAsString()).path("refreshToken").asString());
    }

    private MockHttpServletRequestBuilder bearer(MockHttpServletRequestBuilder request, Actor actor) {
        return request.header("Authorization", actor.token());
    }

    private record Actor(long id, String email, String token, String refresh) {}
}
