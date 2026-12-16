package com.example.demo.checkout.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The shared checkout idempotency registry: one claim per buyer and key across every payment method. */
@Repository
@RequiredArgsConstructor
public class CheckoutRequestRepository {
    private final JdbcClient jdbc;

    /** A committed claim. {@code receiptId} is set for COD; a VNPAY claim is resolved through its payment session. */
    public record Claim(long id, int fingerprintVersion, String fingerprint, long paymentMethodId, long pointsToUse, Long receiptId) {}

    public Optional<Claim> find(long owner, String key) {
        return jdbc.sql("SELECT id, fingerprint_version, request_fingerprint, payment_method_id, points_to_use, receipt_id "
                + "FROM checkout_requests WHERE user_id=:owner AND idempotency_key=:key")
                .param("owner", owner).param("key", key)
                .query((rs, row) -> new Claim(rs.getLong("id"), rs.getInt("fingerprint_version"), rs.getString("request_fingerprint"),
                        rs.getLong("payment_method_id"), rs.getLong("points_to_use"), (Long) rs.getObject("receipt_id"))).optional();
    }

    /** Claims the key. Returns the new claim ID, or empty if another transaction already committed a claim for it. */
    public Optional<Long> claim(long owner, String key, int version, String fingerprint, long methodId, long points, Instant at) {
        return jdbc.sql("INSERT INTO checkout_requests(user_id,idempotency_key,fingerprint_version,request_fingerprint,payment_method_id,"
                + "points_to_use,created_at) VALUES (:owner,:key,:version,:fingerprint,:method,:points,:at) "
                + "ON CONFLICT (user_id, idempotency_key) DO NOTHING RETURNING id")
                .param("owner", owner).param("key", key).param("version", version).param("fingerprint", fingerprint)
                .param("method", methodId).param("points", points).param("at", Timestamp.from(at))
                .query(Long.class).optional();
    }

    /** Points a COD claim at the receipt written in the same transaction. */
    public void attachReceipt(long claimId, long owner, String key) {
        int updated = jdbc.sql("UPDATE checkout_requests SET receipt_id=(SELECT id FROM checkout_receipts "
                + "WHERE customer_id=:owner AND operation='CHECKOUT' AND idempotency_key=:key) WHERE id=:id AND receipt_id IS NULL")
                .param("id", claimId).param("owner", owner).param("key", key).update();
        if (updated != 1) throw new IllegalStateException("Checkout claim already has a result");
    }
}
