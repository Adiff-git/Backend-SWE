package com.example.demo.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.service.CheckoutService;
import com.example.demo.config.CheckoutIntegrationSupport;
import com.example.demo.fixture.inventory.InventoryFixtures;
import com.example.demo.inventory.dto.request.AdminInventoryCommand;
import com.example.demo.inventory.service.AdminInventoryMutationService;
import com.example.demo.order.dto.request.AdminOrderStatusRequest;
import com.example.demo.order.dto.request.CancelOrderRequest;
import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.exception.OrderConflictException;
import com.example.demo.order.service.impl.AdminOrderService;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///admin_order_processing",
    "spring.datasource.hikari.maximum-pool-size=4"
})
class AdminOrderProcessingIT extends CheckoutIntegrationSupport {
    @Autowired CheckoutService checkout;
    @Autowired AdminOrderService admin;
    @Autowired OrderService customer;
    @Autowired AdminInventoryMutationService stock;

    @Test
    void process_shouldConsumeStockAndAuditExactlyOnce_whenTwoAdminsComplete() throws Exception {
        long id = checkoutOrder(true);
        race("orders", "id", id,
                () -> admin.process(fixture.foreign(), id, command(OrderStatus.COMPLETED)),
                () -> admin.process(fixture.owner(), id, command(OrderStatus.COMPLETED)));
        assertState(id, "COMPLETED", "CONSUMED", 8, 0);
        assertThat(auditCount(id)).isOne();
        assertThat(jdbc.queryForMap("""
                SELECT actor_user_id, previous_status, new_status, transitioned_at = completed_at AS same_time
                FROM order_admin_transitions JOIN orders ON orders.id=order_id WHERE order_id=?
                """, id)).containsEntry("previous_status", "SHIPPING").containsEntry("new_status", "COMPLETED")
                .containsEntry("same_time", true);
        assertThat(admin.detail(id).transitions().getFirst().actorUserId()).isIn(fixture.owner(), fixture.foreign());
        assertThatThrownBy(() -> admin.process(fixture.foreign(), id, command(OrderStatus.CANCELLED)))
                .isInstanceOf(OrderConflictException.class);
        assertState(id, "COMPLETED", "CONSUMED", 8, 0);
    }

    @Test
    void process_shouldReleaseStockOnce_whenAdminRacesCustomerCancellation() throws Exception {
        long id = checkoutOrder(false);
        race("orders", "id", id,
                () -> admin.process(fixture.foreign(), id, new AdminOrderStatusRequest(OrderStatus.CANCELLED, new CancelOrderRequest("admin"))),
                () -> customer.cancelOrder(fixture.owner(), id, new CancelOrderRequest("customer")));
        assertState(id, "CANCELLED", "RELEASED", 10, 0);
        String firstReason = jdbc.queryForObject("SELECT cancellation_reason FROM orders WHERE id=?", String.class, id);
        assertThat(firstReason).isIn("admin", "customer");
        long expectedAudits = "admin".equals(firstReason) ? 1 : 0;
        assertThat(auditCount(id)).isEqualTo(expectedAudits);
        admin.process(fixture.foreign(), id, command(OrderStatus.CANCELLED));
        assertThat(auditCount(id)).isEqualTo(expectedAudits);
        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM orders WHERE id=?", String.class, id)).isEqualTo(firstReason);
    }

    @Test
    void process_shouldComposeWithCorrection_whenBothWaitForBalance() throws Exception {
        long id = checkoutOrder(true);
        race("inventory_balances", "original_variant_id", fixture.variant(),
                () -> admin.process(fixture.foreign(), id, command(OrderStatus.COMPLETED)),
                () -> assertThatThrownBy(() -> stock.execute(fixture.foreign(), new AdminInventoryCommand(
                        UUID.randomUUID(), fixture.variant(), AdminInventoryCommand.OperationType.CORRECTION, -10, "Recount")))
                        .isInstanceOf(com.example.demo.inventory.exception.AdminInventoryException.class)
                        .hasMessageContaining("below reserved stock"));
        assertState(id, "COMPLETED", "CONSUMED", 8, 0);
        assertThat(auditCount(id)).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_inventory_operations WHERE admin_id=?",
                Long.class, fixture.foreign())).isZero();
    }

    @Test
    void process_shouldRollbackAuditOrderAndStock_whenCommitFails() {
        long id = checkoutOrder(true);
        jdbc.execute("""
                CREATE FUNCTION reject_admin_transition() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'Injected admin audit commit failure'; END $$
                """);
        jdbc.execute("""
                CREATE CONSTRAINT TRIGGER fail_admin_transition AFTER INSERT ON order_admin_transitions
                DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION reject_admin_transition()
                """);
        try {
            assertThatThrownBy(() -> admin.process(fixture.foreign(), id, command(OrderStatus.COMPLETED)))
                    .hasStackTraceContaining("Injected admin audit commit failure");
            assertState(id, "SHIPPING", "ACTIVE", 10, 2);
            assertThat(auditCount(id)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER fail_admin_transition ON order_admin_transitions");
            jdbc.execute("DROP FUNCTION reject_admin_transition()");
        }
    }

    private long checkoutOrder(boolean shipping) {
        InventoryFixtures.supplyStock(jdbc, fixture.variant(), 10);
        long id = checkout.checkout(fixture.owner(), "Admin_order_key_123", new CheckoutRequest(fixture.address(), 1L, null)).getOrder().getId();
        if (shipping) jdbc.update("UPDATE orders SET status='SHIPPING' WHERE id=?", id);
        assertState(id, shipping ? "SHIPPING" : "PENDING", "ACTIVE", 10, 2);
        return id;
    }

    private static AdminOrderStatusRequest command(OrderStatus target) {
        return new AdminOrderStatusRequest(target, new CancelOrderRequest(null));
    }

    private long auditCount(long id) {
        return jdbc.queryForObject("SELECT count(*) FROM order_admin_transitions WHERE order_id=?", Long.class, id);
    }

    private void assertState(long id, String order, String reservation, long onHand, long reserved) {
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String.class, id)).isEqualTo(order);
        assertThat(jdbc.queryForList("SELECT state FROM inventory_reservations WHERE order_id=?", String.class, id))
                .containsExactly(reservation);
        assertThat(jdbc.queryForMap("SELECT stock, reserved FROM inventory_balances WHERE original_variant_id=?", fixture.variant()))
                .containsEntry("stock", onHand).containsEntry("reserved", reserved);
    }

    private void race(String table, String column, Object key, Runnable first, Runnable second) throws Exception {
        try (var workers = Executors.newFixedThreadPool(2)) {
            var pending = transactions.execute(status -> {
                jdbc.queryForList("SELECT 1 FROM " + table + " WHERE " + column + "=? FOR UPDATE", key);
                var a = workers.submit(first);
                var b = workers.submit(second);
                org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(4)).until(() ->
                        jdbc.queryForObject("""
                                SELECT count(*) FROM pg_stat_activity
                                WHERE datname=current_database() AND wait_event_type='Lock'
                                AND query ILIKE ? AND query ILIKE '%for%update%'
                                """, Long.class, "%" + table + "%") >= 2);
                return java.util.List.of(a, b);
            });
            for (var task : pending) task.get(10, TimeUnit.SECONDS);
        }
    }
}
