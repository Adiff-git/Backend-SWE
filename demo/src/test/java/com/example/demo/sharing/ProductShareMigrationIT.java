package com.example.demo.sharing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

class ProductShareMigrationIT {
    @Test
    void upgradeFrom36PreservesProductsAndEnforcesLinkConstraints() {
        try (var database = new PostgreSQLContainer<>("postgres:17-alpine")) {
            database.start();
            var dataSource = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(dataSource);
            Flyway.configure().dataSource(dataSource).target("36").load().migrate();
            var category = UUID.randomUUID();
            var first = UUID.randomUUID();
            var other = UUID.randomUUID();
            jdbc.update("INSERT INTO categories(id,name) VALUES (?,'Share migration')", category);
            draft(jdbc, first, category);
            var products = jdbc.queryForList("SELECT row_to_json(p)::text FROM products p", String.class);
            var history = jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE success ORDER BY installed_rank");

            var flyway = Flyway.configure().dataSource(dataSource).target("37").load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
            flyway.validate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForList("SELECT row_to_json(p)::text FROM products p", String.class)).isEqualTo(products);
            assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE success AND version<>'37' ORDER BY installed_rank"))
                    .isEqualTo(history);
            assertThat(jdbc.queryForList("SELECT * FROM product_share_links")).isEmpty();

            draft(jdbc, other, category);
            insert(jdbc, first, "aB3xK9pL");
            insert(jdbc, other, "AB3xK9pL");
            assertThat(jdbc.queryForList("SELECT short_code FROM product_share_links ORDER BY short_code", String.class))
                    .containsExactly("AB3xK9pL", "aB3xK9pL");
            assertThat(jdbc.queryForObject("SELECT created_at FROM product_share_links WHERE product_id=?", OffsetDateTime.class, first))
                    .isNotNull();
            assertThat(jdbc.queryForMap("SELECT share_request_count,link_visit_count FROM product_share_links WHERE product_id=?", first))
                    .containsEntry("share_request_count", 0L).containsEntry("link_visit_count", 0L);
            assertThatThrownBy(() -> insert(jdbc, first, "11111111")).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insert(jdbc, null, "aB3xK9pL")).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insert(jdbc, UUID.randomUUID(), "F0000000")).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insert(jdbc, null, "abc_defg")).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("UPDATE product_share_links SET share_request_count=-1"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("UPDATE product_share_links SET link_visit_count=-1"))
                    .isInstanceOf(DataIntegrityViolationException.class);

            jdbc.update("DELETE FROM products WHERE id=?", first);
            draft(jdbc, first, category);
            assertThat(jdbc.queryForObject("SELECT product_id FROM product_share_links WHERE short_code='aB3xK9pL'", UUID.class))
                    .isNull();
            assertThatThrownBy(() -> insert(jdbc, first, "aB3xK9pL")).isInstanceOf(DataIntegrityViolationException.class);
            insert(jdbc, first, "newCode1");
            assertThat(jdbc.queryForList("SELECT * FROM product_share_links")).hasSize(3);
        }
    }

    private static void draft(JdbcTemplate jdbc, UUID product, UUID category) {
        jdbc.update("INSERT INTO products(id,category_id,name,status) VALUES (?,?,'Migration product','DRAFT')", product, category);
    }

    private static void insert(JdbcTemplate jdbc, UUID product, String code) {
        jdbc.update("INSERT INTO product_share_links(product_id,short_code) VALUES (?,?)", product, code);
    }
}
