package com.example.demo.order.repository;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.order.dto.request.AdminOrderFilter;
import com.example.demo.order.dto.response.AdminOrderResponse.Customer;
import com.example.demo.order.dto.response.AdminOrderResponse.Page;
import com.example.demo.order.dto.response.AdminOrderResponse.Summary;
import com.example.demo.order.dto.response.AdminOrderResponse.Transition;
import com.example.demo.order.entity.OrderStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AdminOrderQueries {
    private final JdbcClient jdbc;

    public Page findPage(AdminOrderFilter filter) {
        var where = new StringBuilder(" WHERE TRUE");
        var params = new MapSqlParameterSource();
        if (filter.status() != null) {
            where.append(" AND o.status = :status");
            params.addValue("status", filter.status().name());
        }
        if (filter.orderNumber() != null) {
            where.append(" AND o.order_number = :orderNumber");
            params.addValue("orderNumber", filter.orderNumber());
        }
        if (filter.from() != null) {
            where.append(" AND o.placed_at >= :from");
            params.addValue("from", filter.from().atOffset(ZoneOffset.UTC));
        }
        if (filter.to() != null) {
            where.append(" AND o.placed_at < :to");
            params.addValue("to", filter.to().atOffset(ZoneOffset.UTC));
        }

        long total = jdbc.sql("SELECT count(*) FROM orders o" + where)
                .paramSource(params).query(Long.class).single();
        long pages = total / filter.size() + (total % filter.size() == 0 ? 0 : 1);
        if (filter.offset() >= total) return new Page(List.of(), filter.page(), filter.size(), total, pages);

        String order = "oldest".equals(filter.sort()) ? " ASC" : " DESC";
        List<Summary> rows = jdbc.sql("""
                SELECT o.id, o.order_number, o.placed_at, o.status, o.customer_id,
                       u.display_name, o.payable_total
                FROM orders o JOIN users u ON u.id = o.customer_id
                """ + where + " ORDER BY o.placed_at" + order + ", o.id" + order + " LIMIT :size OFFSET :offset")
                .paramSource(params.addValue("size", filter.size()).addValue("offset", filter.offset()))
                .query((row, index) -> new Summary(row.getLong("id"), row.getString("order_number"),
                        instant(row, "placed_at"), OrderStatus.valueOf(row.getString("status")),
                        new Customer(row.getLong("customer_id"), row.getString("display_name")),
                        new SellingPrice(row.getBigDecimal("payable_total").toBigIntegerExact(), "VND")))
                .list();
        return new Page(rows, filter.page(), filter.size(), total, pages);
    }

    public Customer findCustomer(long id) {
        return jdbc.sql("SELECT id, display_name FROM users WHERE id = :id").param("id", id)
                .query((row, index) -> new Customer(row.getLong("id"), row.getString("display_name"))).single();
    }

    public List<Transition> findTransitions(long id) {
        return jdbc.sql("""
                SELECT actor_user_id, previous_status, new_status, transitioned_at
                FROM order_admin_transitions WHERE order_id = :id
                ORDER BY transitioned_at ASC,
                         CASE new_status
                             WHEN 'CONFIRMED' THEN 1
                             WHEN 'SHIPPING' THEN 2
                             WHEN 'COMPLETED' THEN 3
                             WHEN 'CANCELLED' THEN 4
                             ELSE 5
                         END ASC
                """).param("id", id)
                .query((row, index) -> new Transition(row.getLong("actor_user_id"),
                        OrderStatus.valueOf(row.getString("previous_status")),
                        OrderStatus.valueOf(row.getString("new_status")), instant(row, "transitioned_at"))).list();
    }

    public void recordTransition(long id, Transition transition) {
        jdbc.sql("""
                INSERT INTO order_admin_transitions
                    (order_id, actor_user_id, previous_status, new_status, transitioned_at)
                VALUES (:id, :actor, :previous, :target, :at)
                """).param("id", id).param("actor", transition.actorUserId())
                .param("previous", transition.previousStatus().name()).param("target", transition.newStatus().name())
                .param("at", transition.transitionedAt().atOffset(ZoneOffset.UTC)).update();
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }
}
