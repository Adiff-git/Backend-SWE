package com.example.demo.order.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.fixture.checkout.CheckoutFixtures;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

class AdminSalesMigrationIT {
    @Test
    void migrate_shouldAddTerminalIndexesWithoutRewritingPriorDataOrHistory() {
        try (var postgres = new PostgreSQLContainer<>("postgres:17-alpine")) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var jdbc = new JdbcTemplate(source);
            var transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
            Flyway.configure().dataSource(source).target("35").load().migrate();
            long customer = CheckoutFixtures.customer(jdbc);
            var order = transactions.execute(tx -> CheckoutFixtures.order(jdbc, customer));
            jdbc.update("UPDATE orders SET status='COMPLETED', completed_at=placed_at WHERE id=?", order.id());
            var original = jdbc.queryForMap("SELECT * FROM orders WHERE id=?", order.id());
            var item = jdbc.queryForMap("SELECT * FROM order_items WHERE id=?", order.itemId());
            var history = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank");

            assertThat(Flyway.configure().dataSource(source).target("36").load().migrate().migrationsExecuted).isOne();

            assertThat(jdbc.queryForMap("SELECT * FROM orders WHERE id=?", order.id())).isEqualTo(original);
            assertThat(jdbc.queryForMap("SELECT * FROM order_items WHERE id=?", order.itemId())).isEqualTo(item);
            assertThat(jdbc.queryForList("SELECT * FROM flyway_schema_history WHERE version<>'36' ORDER BY installed_rank"))
                    .isEqualTo(history);
            assertThat(jdbc.queryForList("""
                    SELECT indexdef FROM pg_indexes WHERE tablename='orders'
                    AND indexname IN ('idx_orders_sales_completed_at','idx_orders_sales_cancelled_at') ORDER BY indexname
                    """, String.class)).hasSize(2)
                    .anyMatch(index -> index.contains("(completed_at)") && index.contains("'COMPLETED'"))
                    .anyMatch(index -> index.contains("(cancelled_at)") && index.contains("'CANCELLED'"));
        }
    }
}
