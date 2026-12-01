package com.example.demo.order.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.fixture.inventory.InventoryFixtures;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

class AdminOrderMigrationIT {
    @Test
    void migration_shouldPreserveV32OrdersReservationsAndHistory() {
        try (var database = new PostgreSQLContainer<>("postgres:17-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            var transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
            Flyway.configure().dataSource(source).target("32").load().migrate();
            long user = jdbc.queryForObject("""
                    INSERT INTO users(username,password,account_status,joined_at)
                    VALUES ('admin-order-upgrade', 'fixture', 'ACTIVE', now()) RETURNING id
                    """, Long.class);
            UUID variant = com.example.demo.fixture.inventory.AdminInventoryFixtures.variant(
                    jdbc, transactions, com.example.demo.catalog.entity.ProductStatus.DRAFT, true);
            InventoryFixtures.supplyStock(jdbc, variant, 10);
            long id = transactions.execute(status -> {
                long order = InventoryFixtures.order(jdbc, user, true, variant, 3);
                long item = jdbc.queryForObject("SELECT id FROM order_items WHERE order_id=?", Long.class, order);
                long balance = jdbc.queryForObject("SELECT id FROM inventory_balances WHERE original_variant_id=?", Long.class, variant);
                InventoryFixtures.activeReservation(jdbc, order, item, balance, variant, 3);
                jdbc.update("UPDATE inventory_balances SET reserved=3 WHERE id=?", balance);
                return order;
            });
            var order = jdbc.queryForMap("SELECT * FROM orders WHERE id=?", id);
            var items = jdbc.queryForList("SELECT * FROM order_items WHERE order_id=?", id);
            var reservations = jdbc.queryForList("SELECT * FROM inventory_reservations WHERE order_id=?", id);
            var balances = jdbc.queryForList("SELECT * FROM inventory_balances");
            var history = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank");

            assertThat(Flyway.configure().dataSource(source).target("33").load().migrate().migrationsExecuted).isOne();

            assertThat(jdbc.queryForMap("SELECT * FROM orders WHERE id=?", id)).isEqualTo(order);
            assertThat(jdbc.queryForList("SELECT * FROM order_items WHERE order_id=?", id)).isEqualTo(items);
            assertThat(jdbc.queryForList("SELECT * FROM inventory_reservations WHERE order_id=?", id)).isEqualTo(reservations);
            assertThat(jdbc.queryForList("SELECT * FROM inventory_balances")).isEqualTo(balances);
            assertThat(jdbc.queryForList("SELECT * FROM flyway_schema_history WHERE version<>'33' ORDER BY installed_rank"))
                    .isEqualTo(history);
            assertThat(jdbc.queryForList("SELECT * FROM order_admin_transitions")).isEmpty();
        }
    }
}
