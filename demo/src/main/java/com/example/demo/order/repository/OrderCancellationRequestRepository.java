package com.example.demo.order.repository;

import com.example.demo.order.dto.response.CancellationRequestResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Persistence for cancellation requests. Callers hold the order lock; the user row (points) is always last. */
@Repository
@RequiredArgsConstructor
public class OrderCancellationRequestRepository {
    private static final String SELECT = "SELECT r.id,r.order_id,o.order_number,r.state,r.reason,r.requested_at,r.decided_at,"
            + "r.rejection_reason,r.credited_vnd,r.decided_by FROM order_cancellation_requests r JOIN orders o ON o.id=r.order_id ";
    private final JdbcClient jdbc;

    private CancellationRequestResponse map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new CancellationRequestResponse(rs.getLong("id"), rs.getLong("order_id"), rs.getString("order_number"),
                rs.getString("state"), rs.getString("reason"), rs.getTimestamp("requested_at").toInstant(),
                rs.getTimestamp("decided_at") == null ? null : rs.getTimestamp("decided_at").toInstant(),
                rs.getString("rejection_reason"), (Long) rs.getObject("credited_vnd"), (Long) rs.getObject("decided_by"));
    }

    /** The order's payment method code, or empty for a legacy order without one. */
    public Optional<String> paymentCode(long orderId) {
        return jdbc.sql("SELECT p.code FROM orders o JOIN payment_methods p ON p.id=o.payment_method_id WHERE o.id=:id")
                .param("id", orderId).query(String.class).optional();
    }

    public boolean hasOpen(long orderId) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM order_cancellation_requests WHERE order_id=:id AND state='REQUESTED')")
                .param("id", orderId).query(Boolean.class).single();
    }

    public Optional<CancellationRequestResponse> findOpen(long orderId) { return one(SELECT + "WHERE r.order_id=:id AND r.state='REQUESTED'", orderId); }

    /** Locks the open request row of an order, if any. The order lock was taken first. */
    public Optional<CancellationRequestResponse> lockOpen(long orderId) {
        return one(SELECT + "WHERE r.order_id=:id AND r.state='REQUESTED' FOR UPDATE OF r", orderId);
    }

    /** Refunded points recorded in point_ledger for a cancelled paid order (covers direct admin cancellations without a request). */
    public Optional<Long> refundedAmount(long orderId) {
        return jdbc.sql("SELECT amount FROM point_ledger WHERE entry_type='ORDER_REFUND' AND order_id=:id")
                .param("id", orderId).query(Long.class).optional();
    }

    /** The newest request of the order, whatever its state. */
    public Optional<CancellationRequestResponse> findLatest(long orderId) {
        return one(SELECT + "WHERE r.order_id=:id ORDER BY r.id DESC LIMIT 1", orderId);
    }

    public Optional<CancellationRequestResponse> find(long id) { return one(SELECT + "WHERE r.id=:id", id); }

    /** Locks the request row. The order lock was taken first. */
    public Optional<CancellationRequestResponse> lock(long id) { return one(SELECT + "WHERE r.id=:id FOR UPDATE OF r", id); }

    public Optional<Long> orderIdOf(long id) {
        return jdbc.sql("SELECT order_id FROM order_cancellation_requests WHERE id=:id").param("id", id).query(Long.class).optional();
    }

    private Optional<CancellationRequestResponse> one(String sql, long id) { return jdbc.sql(sql).param("id", id).query(this::map).optional(); }

    public long insert(long orderId, long userId, String reason, Instant now) {
        return jdbc.sql("INSERT INTO order_cancellation_requests(order_id,user_id,reason,requested_at) VALUES (:order,:user,:reason,:now) RETURNING id")
                .param("order", orderId).param("user", userId).param("reason", reason).param("now", Timestamp.from(now)).query(Long.class).single();
    }

    public void refunded(long id, long admin, long ledgerEntryId, long creditedVnd, Instant now) {
        change("UPDATE order_cancellation_requests SET state='REFUNDED', decided_at=:now, decided_by=:admin, ledger_entry_id=:ledger, "
                + "credited_vnd=:credited WHERE id=:id AND state='REQUESTED'", id, now, "admin", admin, "ledger", ledgerEntryId, "credited", creditedVnd);
    }

    public void rejected(long id, long admin, String reason, Instant now) {
        change("UPDATE order_cancellation_requests SET state='REJECTED', decided_at=:now, decided_by=:admin, rejection_reason=:reason "
                + "WHERE id=:id AND state='REQUESTED'", id, now, "admin", admin, "reason", reason);
    }

    private void change(String sql, long id, Instant now, Object... params) {
        var spec = jdbc.sql(sql).param("id", id).param("now", Timestamp.from(now));
        for (int i = 0; i < params.length; i += 2) spec = spec.param((String) params[i], params[i + 1]);
        if (spec.update() != 1) throw new IllegalStateException("Cancellation request " + id + " is no longer open");
    }

    @io.swagger.v3.oas.annotations.media.Schema(name = "CancellationRequestPage")
    public record Page(List<CancellationRequestResponse> items, int page, int size, long totalElements, long totalPages) {}

    public Page page(String state, int page, int size) {
        String where = state == null ? "" : "WHERE r.state=:state ";
        var count = jdbc.sql("SELECT COUNT(*) FROM order_cancellation_requests r " + where);
        var rows = jdbc.sql(SELECT + where + "ORDER BY r.id DESC LIMIT :size OFFSET :offset");
        if (state != null) { count = count.param("state", state); rows = rows.param("state", state); }
        long total = count.query(Long.class).single();
        var items = rows.param("size", size).param("offset", (long) page * size).query(this::map).list();
        return new Page(items, page, size, total, (total + size - 1) / size);
    }
}
