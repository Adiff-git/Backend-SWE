package com.example.demo.order.repository;

import com.example.demo.order.dto.response.OrderPaymentResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Reads and the one write that needs an actor. The record itself is created and moved by database triggers
 * as the order is placed, completed or cancelled, so every writer of {@code orders} stays consistent.
 */
@Repository
@RequiredArgsConstructor
public class OrderPaymentRepository {
    private final JdbcClient jdbc;

    private OrderPaymentResponse map(ResultSet rs, int n) throws SQLException {
        Timestamp paid = rs.getTimestamp("paid_at");
        Timestamp refunded = rs.getTimestamp("refunded_at");
        return new OrderPaymentResponse(rs.getString("method_code"), rs.getString("status"), rs.getLong("amount_vnd"),
                rs.getLong("points_used_vnd"), paid == null ? null : paid.toInstant(), refunded == null ? null : refunded.toInstant(),
                (Long) rs.getObject("payment_session_id"), (Long) rs.getObject("confirmed_by"));
    }

    public Optional<OrderPaymentResponse> find(long orderId) {
        return jdbc.sql("SELECT method_code,status,amount_vnd,points_used_vnd,paid_at,refunded_at,payment_session_id,confirmed_by "
                + "FROM order_payments WHERE order_id=:id").param("id", orderId).query(this::map).optional();
    }

    /** Payment status by order id, for list pages. */
    public Map<Long, String> statuses(Collection<Long> orderIds) {
        Map<Long, String> result = new HashMap<>();
        if (orderIds.isEmpty()) return result;
        jdbc.sql("SELECT order_id,status FROM order_payments WHERE order_id IN (:ids)").param("ids", orderIds)
                .query((rs, n) -> result.put(rs.getLong("order_id"), rs.getString("status"))).list();
        return result;
    }

    /** Records which admin collected the COD cash. A no-op for an order with nothing to collect or already confirmed. */
    public void confirmCod(long orderId, long adminId) {
        jdbc.sql("UPDATE order_payments SET confirmed_by=:admin WHERE order_id=:id AND method_code='COD' AND status='PAID' "
                + "AND amount_vnd>0 AND confirmed_by IS NULL").param("admin", adminId).param("id", orderId).update();
    }
}
