package com.example.demo.checkout.payment;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PaymentMethodCatalog {
    // V39 reserves this ID for the original COD method, including legacy receipt replay.
    public static final long COD_ID = 1L;

    private final JdbcTemplate jdbc;

    public List<PaymentMethod> listActive() {
        return jdbc.query("""
                SELECT id, code, name FROM payment_methods WHERE active ORDER BY id
                """, (row, index) -> new PaymentMethod(row.getLong("id"), row.getString("code"), row.getString("name")));
    }

    public boolean lockActive(Long id) {
        return !jdbc.queryForList("""
                SELECT id FROM payment_methods WHERE id = ? AND active FOR SHARE
                """, Long.class, id).isEmpty();
    }

    /** True for the VNPAY method, which is resolved by code because only COD has a reserved ID. */
    public boolean isVnpay(Long id) {
        return !jdbc.queryForList("SELECT id FROM payment_methods WHERE id = ? AND code = 'VNPAY'", Long.class, id).isEmpty();
    }

    public record PaymentMethod(long id, String code, String name) { }
}
