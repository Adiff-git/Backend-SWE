package com.example.demo.checkout.payment;

import com.example.demo.store.service.StorePaymentMethodPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PaymentMethodCatalog implements StorePaymentMethodPort {
    // V39 reserves this ID for the original COD method, including legacy receipt replay.
    public static final long COD_ID = 1L;

    private final JdbcTemplate jdbc;
    private final VnpayProperties vnpayProperties;

    /** Active payment methods that are also backed by a working runtime integration (UC-047 A8). */
    public List<PaymentMethod> listActive() {
        boolean vnpayReady = vnpayProperties.enabled();
        return jdbc.query("""
                SELECT id, code, name FROM payment_methods WHERE active ORDER BY id
                """, (row, index) -> new PaymentMethod(row.getLong("id"), row.getString("code"), row.getString("name")))
                .stream()
                .filter(pm -> !"VNPAY".equals(pm.code()) || vnpayReady)
                .toList();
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

    @Override
    public List<ConfiguredPaymentMethod> listAll() {
        boolean vnpayReady = vnpayProperties.enabled();
        return jdbc.query("""
                SELECT code, name, active FROM payment_methods ORDER BY id
                """, (row, index) -> {
            String code = row.getString("code");
            boolean available = !"VNPAY".equals(code) || vnpayReady;
            return new ConfiguredPaymentMethod(code, row.getString("name"), row.getBoolean("active"), available);
        });
    }

    @Override
    public List<String> updateActiveFlags(Map<String, Boolean> activeByCode) {
        List<String> unknown = new ArrayList<>();
        for (Map.Entry<String, Boolean> entry : activeByCode.entrySet()) {
            int updated = jdbc.update("UPDATE payment_methods SET active = ? WHERE code = ?",
                    entry.getValue(), entry.getKey());
            if (updated == 0) {
                unknown.add(entry.getKey());
            }
        }
        return unknown;
    }

    public record PaymentMethod(long id, String code, String name) { }
}
