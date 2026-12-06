package com.example.demo.order.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.service.CheckoutService;
import com.example.demo.cart.service.CartVoucherService;
import com.example.demo.config.CheckoutIntegrationSupport;
import com.example.demo.fixture.checkout.CheckoutFixtures;
import com.example.demo.fixture.inventory.InventoryFixtures;
import com.example.demo.fixture.voucher.VoucherFixtures;
import com.example.demo.order.dto.request.AdminSalesRequest;
import com.example.demo.order.repository.AdminSalesQueries;
import com.example.demo.order.service.OrderCompletionService;
import com.example.demo.order.service.impl.AdminSalesService;
import com.example.demo.user.service.UserService;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMockMvc
@TestPropertySource(properties = {"spring.datasource.url=jdbc:tc:postgresql:17-alpine:///admin_sales",
        "spring.datasource.hikari.maximum-pool-size=4"})
class AdminSalesOverviewIT extends CheckoutIntegrationSupport {
    private static final String PATH = "/api/admin/sales/overview";
    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-11-04T00:00:00Z");
    @Autowired AdminSalesService reports;
    @Autowired OrderCompletionService completion;
    @Autowired CheckoutService checkout;
    @Autowired CartVoucherService vouchers;
    @Autowired MockMvc mvc;
    @Autowired UserService users;
    @Autowired PasswordEncoder passwords;
    @Autowired JsonMapper json;
    @Autowired JwtEncoder encoder;
    @Autowired JwtDecoder decoder;
    @MockitoSpyBean AdminSalesQueries queries;
    @MockitoSpyBean JdbcClient jdbcClient;

    @Test
    void overview_shouldSeparateEventTimestampsAndPreserveHistoricalProductFacts() {
        UUID first = product("00000000-0000-0000-0000-000000000001");
        UUID second = product("00000000-0000-0000-0000-000000000002");
        UUID removed = product("00000000-0000-0000-0000-000000000003");
        long start = order("COMPLETED", FROM.minusSeconds(60), FROM, 31,
                new Item(first, "Earlier name", 1, 10), new Item(second, "Second product", 3, 10));
        order("COMPLETED", FROM.plusSeconds(5), FROM.plusSeconds(10), 40,
                new Item(first, "Historical rename", 2, 10), new Item(removed, "Historical rename", 2, 10));
        order("COMPLETED", FROM.plusSeconds(15), TO, 100, new Item(first, "Outside", 10, 10));
        order("CANCELLED", FROM.minusSeconds(100), FROM, 10, new Item(first, "Cancelled", 1, 10));
        order("CANCELLED", FROM.plusSeconds(15), TO, 10, new Item(first, "Cancelled outside", 1, 10));
        for (String state : List.of("PENDING", "CONFIRMED", "SHIPPING", "FAILED")) {
            order(state, FROM, null, 10, new Item(first, state, 1, 10));
        }
        jdbc.update("UPDATE products SET name='Current name', status='ARCHIVED' WHERE id=?", first);
        jdbc.update("DELETE FROM products WHERE id=?", removed);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_items WHERE order_id=? AND product_id IS NOT NULL",
                Long.class, start)).isEqualTo(2);

        var report = reports.overview(report(FROM, TO), TO);
        assertThat(report.ordersPlaced()).isEqualTo(7);
        assertThat(report.completedOrders()).isEqualTo(2);
        assertThat(report.cancelledOrders()).isOne();
        assertThat(report.completedOrderValue().getAmount()).isEqualTo(BigInteger.valueOf(71));
        assertThat(report.completedUnitsSold()).isEqualTo(BigInteger.valueOf(8));
        assertThat(report.dailyTrend()).hasSize(3);
        assertThat(report.dailyTrend().getFirst().completedOrderValue().getAmount()).isEqualTo(BigInteger.valueOf(71));
        assertThat(report.dailyTrend().getLast().completedOrderValue().getAmount()).isZero();
        assertThat(report.unlinkedProducts().unitsSold()).isEqualTo(BigInteger.TWO);
        assertThat(report.unlinkedProducts().merchandiseSalesValue().getAmount()).isEqualTo(BigInteger.valueOf(20));
        assertThat(report.topProducts().items()).extracting(row -> row.productId()).containsExactly(first, second);
        var winner = report.topProducts().items().getFirst();
        assertThat(winner.productNameSnapshot()).isEqualTo("Historical rename");
        assertThat(winner.status()).isEqualTo("ARCHIVED");
        assertThat(winner.onHand()).isNull();

        UUID category = jdbc.queryForObject("SELECT category_id FROM products WHERE id=?", UUID.class, first);
        var bySearch = reports.overview(new AdminSalesRequest(FROM, TO, 0, 1, AdminSalesRequest.Sort.VALUE, category,
                "HISTORICAL"), TO);
        assertThat(bySearch.topProducts().totalElements()).isOne();
        assertThat(bySearch.completedOrderValue().getAmount()).isEqualTo(report.completedOrderValue().getAmount());
        var pastEnd = reports.overview(new AdminSalesRequest(FROM, TO, 12, 1, AdminSalesRequest.Sort.UNITS, null, null), TO);
        assertThat(pastEnd.topProducts().items()).isEmpty();
        assertThat(pastEnd.topProducts().totalPages()).isEqualTo(2);
    }

    @Test
    void overview_shouldReadRealVoucherAdjustedCheckoutAndPreserveInventoryHistory() {
        long grant = transactions.execute(tx -> {
            long voucher = VoucherFixtures.definition(jdbc, "SALES_VOUCHER", "FIXED_AMOUNT", BigDecimal.TEN, 1L, 1L);
            long usage = VoucherFixtures.usage(jdbc, voucher, fixture.owner());
            return VoucherFixtures.grant(jdbc, voucher, fixture.owner(), usage, Instant.now().minusSeconds(5));
        });
        vouchers.applyVoucher(fixture.owner(), grant);
        transactions.executeWithoutResult(tx -> CheckoutFixtures.additionalItem(entities, fixture.cart(), true));
        Instant from = Instant.now().minusSeconds(2);
        var receipt = checkout.checkout(fixture.owner(), "Sales_voucher_key_123", new CheckoutRequest(fixture.address(), 1L, null));
        long id = receipt.getOrder().getId();
        jdbc.update("UPDATE orders SET status='SHIPPING' WHERE id=?", id);
        completion.completeOrder(fixture.owner(), id);
        Instant to = Instant.now().plusSeconds(2);
        var request = report(from, to);
        var report = reports.overview(request, to);
        assertThat(report.completedOrders()).isOne();
        assertThat(report.completedUnitsSold()).isEqualTo(BigInteger.valueOf(4));
        assertThat(jdbc.queryForObject("SELECT voucher_discount FROM orders WHERE id=?", BigDecimal.class, id))
                .isEqualByComparingTo(BigDecimal.TEN);
        assertThat(report.completedOrderValue().getAmount()).isEqualTo(receipt.getOrder().getPayableTotal().getAmount());
        assertThat(report.topProducts().items().stream().map(p -> p.merchandiseSalesValue().getAmount())
                .reduce(BigInteger.ZERO, BigInteger::add)).isEqualTo(receipt.getOrder().getMerchandiseTotal().getAmount());
        assertThat(report.topProducts().items()).allSatisfy(p -> assertThat(p.onHand()).isEqualTo(BigInteger.valueOf(998)));
        assertThat(jdbc.queryForList("SELECT state FROM inventory_reservations WHERE order_id=?", String.class, id))
                .containsOnly("CONSUMED").hasSize(2);
        assertThat(reports.overview(request, to).completedOrderValue().getAmount()).isEqualTo(report.completedOrderValue().getAmount());
    }

    @Test
    void overview_shouldRankByEitherMetricAndGroupDifferentVariantsOfOneProduct() {
        UUID first = product("00000000-0000-0000-0000-000000000004");
        UUID second = product("00000000-0000-0000-0000-000000000005");
        UUID firstVariant = variant(first, "FIRST-DISABLED", 4);
        UUID otherVariant = variant(first, "FIRST-OTHER", 6);
        order("COMPLETED", FROM, FROM, 20,
                new Item(first, firstVariant, "First variant snapshot", 2, BigDecimal.valueOf(5)),
                new Item(first, otherVariant, "Second variant snapshot", 2, BigDecimal.valueOf(5)));
        order("COMPLETED", FROM, FROM, 100, new Item(second, "More value", 1, 100));
        jdbc.update("UPDATE products SET status='UNPUBLISHED' WHERE id=?", first);
        var byUnits = reports.overview(report(FROM, TO), TO);
        assertThat(byUnits.topProducts().items()).extracting(row -> row.productId()).containsExactly(first, second);
        var best = byUnits.topProducts().items().getFirst();
        assertThat(best.unitsSold()).isEqualTo(BigInteger.valueOf(4));
        assertThat(best.productNameSnapshot()).isEqualTo("Second variant snapshot");
        assertThat(best.status()).isEqualTo("UNPUBLISHED");
        assertThat(best.onHand()).isEqualTo(BigInteger.TEN);
        var byValue = reports.overview(new AdminSalesRequest(FROM, TO, 0, 20, AdminSalesRequest.Sort.VALUE,
                null, null), TO);
        assertThat(byValue.topProducts().items()).extracting(row -> row.productId()).containsExactly(second, first);
        InventoryFixtures.supplyStock(jdbc, otherVariant, 0);
        InventoryFixtures.removeUnusedBalance(jdbc, otherVariant);
        assertThat(reports.overview(report(FROM, TO), TO).topProducts().items().getFirst().onHand()).isNull();
    }

    @Test
    void overview_shouldKeepHugeMoneyAndQuantitiesExactAndBoundSql() {
        BigDecimal price = new BigDecimal("900719925474099312345");
        var item = new Item(fixture.product(), "Exact historical value", Integer.MAX_VALUE, price);
        BigDecimal payable = item.amount();
        order("COMPLETED", FROM, FROM.plusSeconds(5), payable, item);
        order("COMPLETED", FROM, FROM.plusSeconds(5), payable, item);
        assertThatThrownBy(() -> order("COMPLETED", FROM, FROM.plusSeconds(6), new BigDecimal("1.01"),
                new Item(fixture.product(), "Unsupported fractional VND", 1, new BigDecimal("1.01"))))
                .hasStackTraceContaining("ck_orders_");
        clearInvocations(jdbcClient);
        var report = reports.overview(report(FROM, TO), TO);
        assertThat(report.completedUnitsSold()).isEqualTo(BigInteger.valueOf(4_294_967_294L));
        assertThat(report.completedOrderValue().getAmount()).isEqualTo(payable.toBigIntegerExact().multiply(BigInteger.TWO));

        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcClient, times(3)).sql(sql.capture());
        var params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                .addValue("from", at(FROM)).addValue("to", at(TO))
                .addValue("categoryId", null, java.sql.Types.OTHER).addValue("query", null, java.sql.Types.VARCHAR)
                .addValue("size", 20).addValue("offset", 0);
        for (String statement : sql.getAllValues()) {
            var plan = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(
                    java.util.Objects.requireNonNull(jdbc.getDataSource()))
                    .queryForList("EXPLAIN (ANALYZE, BUFFERS, COSTS OFF) " + statement, params, String.class);
            assertThat(plan).anyMatch(line -> line.contains("Aggregate"));
            if (statement.contains("LIMIT :size")) assertThat(plan).anyMatch(line -> line.contains("Limit"));
        }
    }

    @Test
    void overview_shouldObserveOneSnapshotAcrossAConcurrentCompletion() {
        long id = order("SHIPPING", FROM, null, 30, new Item(fixture.product(), "Shipped product", 3, 10));
        Instant to = Instant.now().plusSeconds(10);
        var request = report(FROM, to);
        doAnswer(call -> {
            var events = call.callRealMethod();
            assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
            assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
            try (var worker = java.util.concurrent.Executors.newSingleThreadExecutor()) {
                worker.submit(() -> completion.completeOrder(fixture.owner(), id))
                        .get(10, java.util.concurrent.TimeUnit.SECONDS);
            }
            return events;
        }).when(queries).events(request);
        var before = reports.overview(request, to);
        assertThat(before.ordersPlaced()).isOne();
        assertThat(before.completedOrders()).isZero();
        assertThat(before.topProducts().items()).isEmpty();
        assertThat(before.dailyTrend()).allMatch(day -> day.completedOrders() == 0);
        var after = reports.overview(report(FROM, to.plusSeconds(1)), to);
        assertThat(after.completedOrders()).isOne();
        assertThat(after.completedOrderValue().getAmount()).isEqualTo(BigInteger.valueOf(30));
        assertThat(after.topProducts().items()).hasSize(1);
    }

    @Test
    void overview_shouldRequireAnActiveAdministratorAndReturnProtectedZeroReport() throws Exception {
        Actor admin = actor(true);
        Actor customer = actor(false);
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
        mvc.perform(bearer(get(PATH), customer)).andExpect(status().isForbidden());
        var decoded = decoder.decode(admin.token().substring(7));
        var claims = JwtClaimsSet.builder().claims(old -> old.putAll(decoded.getClaims()))
                .issuedAt(Instant.now().minusSeconds(600)).expiresAt(Instant.now().minusSeconds(300)).build();
        String expired = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        mvc.perform(get(PATH).header("Authorization", "Bearer " + expired)).andExpect(status().isUnauthorized());
        mvc.perform(bearer(get(PATH).param("from", FROM.toString()).param("to", TO.toString()), admin))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.completedOrderValue.amount").value(0))
                .andExpect(jsonPath("$.completedOrderValue.currency").value("VND"))
                .andExpect(jsonPath("$.ordersPlaced").value(0)).andExpect(jsonPath("$.completedOrders").value(0))
                .andExpect(jsonPath("$.cancelledOrders").value(0)).andExpect(jsonPath("$.topProducts.items").isEmpty())
                .andExpect(jsonPath("$.dailyTrend.length()").value(3))
                .andExpect(jsonPath("$.dailyTrend[0].date").value("2026-11-01"))
                .andExpect(jsonPath("$.customerId").doesNotExist());
        mvc.perform(bearer(get(PATH).param("from", FROM.toString()), admin)).andExpect(status().isBadRequest());
        mvc.perform(bearer(get("/api/admin/sales/trends"), admin)).andExpect(status().isForbidden());
        for (String state : List.of("INACTIVE", "SUSPENDED", "BANNED")) {
            jdbc.update("UPDATE users SET account_status=? WHERE id=?", state, admin.id());
            mvc.perform(bearer(get(PATH), admin)).andExpect(status().isUnauthorized());
        }
        jdbc.update("UPDATE users SET account_status='ACTIVE' WHERE id=?", admin.id());
        jdbc.update("UPDATE authentication_sessions SET revoked_at=now(),revocation_reason='LOGOUT' WHERE user_id=?", admin.id());
        mvc.perform(bearer(get(PATH), admin)).andExpect(status().isUnauthorized());
    }

    private UUID product(String identifier) {
        UUID id = UUID.fromString(identifier);
        UUID category = jdbc.queryForObject("SELECT category_id FROM products WHERE id=?", UUID.class, fixture.product());
        jdbc.update("INSERT INTO products(id,category_id,name,status) VALUES (?,?,?,'DRAFT')",
                id, category, "Catalog title");
        return id;
    }

    private UUID variant(UUID id, String sku, long stock) {
        UUID variant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO product_variants(id,product_id,sku,option_combination,base_price,enabled)
                VALUES (?,?,?,jsonb_build_object('model',?::text),10,false)
                """, variant, id, sku, sku);
        jdbc.update("UPDATE inventory_balances SET stock=? WHERE product_variant_id=?", stock, variant);
        return variant;
    }

    private long order(String status, Instant placed, Instant end, long payable, Item... items) {
        return order(status, placed, end, BigDecimal.valueOf(payable), items);
    }

    private long order(String status, Instant placed, Instant end, BigDecimal payable, Item... items) {
        return transactions.execute(tx -> {
            BigDecimal merchandise = java.util.Arrays.stream(items).map(Item::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            long id = jdbc.queryForObject("""
                    INSERT INTO orders(customer_id,order_number,placed_at,status,recipient_name_snapshot,
                        recipient_phone_snapshot,delivery_address_snapshot,merchandise_total,payable_total,
                        inventory_managed,completed_at,cancelled_at)
                    VALUES (?, ?, ?, ?, 'Private recipient', '0123456789', 'Private address', ?, ?, false, ?, ?)
                    RETURNING id
                    """, Long.class, fixture.owner(), "SALES-" + UUID.randomUUID(), at(placed), status, merchandise, payable,
                    "COMPLETED".equals(status) ? at(end) : null, "CANCELLED".equals(status) ? at(end) : null);
            for (Item item : items) {
                jdbc.update("""
                        INSERT INTO order_items(order_id,product_id,product_variant_id,product_name_snapshot,variant_sku_snapshot,
                            variant_options_snapshot,quantity,unit_price_snapshot,line_total)
                        VALUES (?,?,?,?,'ORDER-TIME-SKU','{}',?,?,?)
                        """, id, item.product(), item.variant(), item.name(), item.quantity(), item.price(), item.amount());
            }
            return id;
        });
    }

    private static OffsetDateTime at(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }

    private static AdminSalesRequest report(Instant from, Instant to) {
        return new AdminSalesRequest(from.truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                to.truncatedTo(java.time.temporal.ChronoUnit.MICROS), 0, 20, AdminSalesRequest.Sort.UNITS, null, null);
    }

    private Actor actor(boolean admin) throws Exception {
        String email = "sales-" + UUID.randomUUID() + "@example.test";
        long id = users.createVerifiedAccount(email, passwords.encode("Password 123"), Instant.now());
        if (admin) {
            jdbc.update("INSERT INTO roles(name) VALUES ('ADMIN') ON CONFLICT DO NOTHING");
            jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='ADMIN'", id);
        }
        var result = mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("identifier", email, "password", "Password 123"))))
                .andExpect(status().isOk()).andReturn();
        return new Actor(id, result.getResponse().getHeader("Authorization"));
    }

    private static MockHttpServletRequestBuilder bearer(MockHttpServletRequestBuilder request, Actor actor) {
        return request.header("Authorization", actor.token());
    }

    private record Actor(long id, String token) {}
    private record Item(UUID product, UUID variant, String name, int quantity, BigDecimal price) {
        Item(UUID product, String name, int quantity, long price) {
            this(product, null, name, quantity, BigDecimal.valueOf(price));
        }
        Item(UUID product, String name, int quantity, BigDecimal price) {
            this(product, null, name, quantity, price);
        }
        BigDecimal amount() { return price.multiply(BigDecimal.valueOf(quantity)); }
    }
}
