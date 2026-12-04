package com.example.demo.sharing;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class ProductShareStore {
    private final JdbcClient jdbc;

    Optional<String> countExistingRequest(UUID productId) {
        return jdbc.sql("""
                UPDATE product_share_links
                SET share_request_count = share_request_count + 1
                WHERE product_id = :productId
                RETURNING short_code
                """).param("productId", productId).query(String.class).optional();
    }

    boolean tryCreate(UUID productId, String code) {
        return jdbc.sql("""
                INSERT INTO product_share_links (product_id, short_code, share_request_count)
                VALUES (:productId, :code, 1)
                ON CONFLICT DO NOTHING
                """).param("productId", productId).param("code", code).update() == 1;
    }

    Optional<UUID> findProduct(String code) {
        return jdbc.sql("""
                SELECT product_id FROM product_share_links
                WHERE short_code = :code AND product_id IS NOT NULL
                """).param("code", code).query(UUID.class).optional();
    }

    void countVisit(String code) {
        jdbc.sql("""
                UPDATE product_share_links
                SET link_visit_count = link_visit_count + 1
                WHERE short_code = :code
                """).param("code", code).update();
    }
}
