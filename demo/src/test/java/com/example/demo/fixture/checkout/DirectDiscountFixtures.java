package com.example.demo.fixture.checkout;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

public final class DirectDiscountFixtures {
    private DirectDiscountFixtures() {}

    public static int set(JdbcTemplate jdbc, UUID product, Number percentage, boolean enabled) {
        return set(jdbc, product, percentage, enabled, null);
    }

    public static int set(JdbcTemplate jdbc, UUID product, Number percentage, boolean enabled, Timestamp endsAt) {
        return jdbc.update("""
                WITH discount AS (
                    INSERT INTO direct_discounts(id, name, percentage, enabled, ends_at)
                    VALUES (?, 'Fixture discount', ?, ?, ?)
                    ON CONFLICT (id) DO UPDATE
                        SET percentage = EXCLUDED.percentage, enabled = EXCLUDED.enabled,
                            ends_at = COALESCE(EXCLUDED.ends_at, direct_discounts.ends_at)
                    RETURNING id
                )
                UPDATE products SET direct_discount_id = discount.id FROM discount WHERE products.id = discount.id
                """, product, new BigDecimal(percentage.toString()), enabled, endsAt);
    }
}
