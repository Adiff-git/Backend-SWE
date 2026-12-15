package com.example.demo.order.repository;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.order.dto.request.AdminSalesRequest;
import com.example.demo.order.dto.request.AdminSalesStatisticsRequest;
import com.example.demo.order.dto.response.AdminSalesStatistics.PaymentMethodBreakdown;
import com.example.demo.order.dto.response.AdminSalesStatistics.RefundSummary;
import com.example.demo.order.dto.response.AdminSalesStatistics.StatusBreakdown;
import com.example.demo.order.entity.OrderStatus;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AdminSalesStatisticsQueries {
    private static final String COMPLETIONS = """
            SELECT id, completed_at, merchandise_total, voucher_discount, shipping_fee,
                   payable_total, points_used_vnd, cash_payable_vnd, payment_method_id
            FROM orders
            WHERE status = 'COMPLETED' AND completed_at >= :from AND completed_at < :to
            """;

    private final JdbcClient jdbc;

    public record RawSummary(
            long ordersPlaced,
            long completedOrders,
            long cancelledOrders,
            BigInteger completedUnitsSold,
            BigInteger grossMerchandiseValue,
            BigInteger voucherDiscountTotal,
            BigInteger shippingFeeTotal,
            BigInteger netRevenue,
            BigInteger completedOrderValue,
            BigInteger pointsRedeemedRevenue,
            BigInteger cashRevenue,
            BigInteger unlinkedUnits,
            BigInteger unlinkedValue) {}

    public record RawDailyTrend(
            LocalDate date,
            long completedOrders,
            BigInteger netRevenue,
            BigInteger completedOrderValue,
            BigInteger unitsSold) {}

    public record RawProduct(
            UUID productId,
            String productNameSnapshot,
            String primarySku,
            String status,
            BigInteger onHand,
            BigInteger unitsSold,
            BigInteger merchandiseSalesValue) {}

    public record RawProductPage(List<RawProduct> items, long totalElements) {}

    public RawSummary summary(Instant from, Instant to) {
        return jdbc.sql("""
                WITH eligible AS (
                """ + COMPLETIONS + """
                ), order_agg AS (
                    SELECT count(*) AS completed_orders,
                           coalesce(sum(merchandise_total), 0) AS gross_merchandise,
                           coalesce(sum(voucher_discount), 0) AS voucher_discount,
                           coalesce(sum(shipping_fee), 0) AS shipping_fee,
                           coalesce(sum(merchandise_total - voucher_discount), 0) AS net_revenue,
                           coalesce(sum(payable_total), 0) AS completed_value,
                           coalesce(sum(points_used_vnd), 0) AS points_used,
                           coalesce(sum(cash_payable_vnd), 0) AS cash_payable
                    FROM eligible
                ), item_agg AS (
                    SELECT coalesce(sum(i.quantity::bigint), 0) AS units,
                           coalesce(sum(i.quantity::bigint) FILTER (WHERE i.product_id IS NULL), 0) AS unlinked_units,
                           coalesce(sum(i.line_total) FILTER (WHERE i.product_id IS NULL), 0) AS unlinked_value
                    FROM eligible e JOIN order_items i ON i.order_id = e.id
                )
                SELECT (SELECT count(*) FROM orders WHERE placed_at >= :from AND placed_at < :to) AS placed,
                       (SELECT count(*) FROM orders WHERE status = 'CANCELLED'
                           AND cancelled_at >= :from AND cancelled_at < :to) AS cancelled,
                       o.completed_orders, o.gross_merchandise, o.voucher_discount, o.shipping_fee,
                       o.net_revenue, o.completed_value, o.points_used, o.cash_payable,
                       i.units, i.unlinked_units, i.unlinked_value
                FROM order_agg o CROSS JOIN item_agg i
                """).paramSource(period(from, to))
                .query((row, idx) -> new RawSummary(
                        row.getLong("placed"),
                        row.getLong("completed_orders"),
                        row.getLong("cancelled"),
                        integer(row, "units"),
                        integer(row, "gross_merchandise"),
                        integer(row, "voucher_discount"),
                        integer(row, "shipping_fee"),
                        integer(row, "net_revenue"),
                        integer(row, "completed_value"),
                        integer(row, "points_used"),
                        integer(row, "cash_payable"),
                        integer(row, "unlinked_units"),
                        integer(row, "unlinked_value")))
                .single();
    }

    public List<PaymentMethodBreakdown> paymentBreakdown(Instant from, Instant to) {
        return jdbc.sql("""
                SELECT coalesce(pm.code, 'LEGACY') AS method_code,
                       count(*) AS completed_orders,
                       coalesce(sum(o.merchandise_total - o.voucher_discount), 0) AS net_revenue,
                       coalesce(sum(o.payable_total), 0) AS completed_value
                FROM orders o
                LEFT JOIN payment_methods pm ON pm.id = o.payment_method_id
                WHERE o.status = 'COMPLETED' AND o.completed_at >= :from AND o.completed_at < :to
                GROUP BY coalesce(pm.code, 'LEGACY')
                ORDER BY completed_orders DESC, method_code ASC
                """).paramSource(period(from, to))
                .query((row, idx) -> new PaymentMethodBreakdown(
                        row.getString("method_code"),
                        row.getLong("completed_orders"),
                        vnd(integer(row, "net_revenue")),
                        vnd(integer(row, "completed_value"))))
                .list();
    }

    public RefundSummary refundSummary(Instant from, Instant to) {
        return jdbc.sql("""
                SELECT count(*) FILTER (WHERE entry_type = 'ORDER_REFUND') AS refund_count,
                       coalesce(sum(abs(amount)) FILTER (WHERE entry_type = 'ORDER_REFUND'), 0) AS refund_amount,
                       count(*) FILTER (WHERE entry_type = 'PAYMENT_CREDIT') AS credit_count,
                       coalesce(sum(abs(amount)) FILTER (WHERE entry_type = 'PAYMENT_CREDIT'), 0) AS credit_amount,
                       count(*) FILTER (WHERE entry_type = 'CASH_OUT') AS cashout_count,
                       coalesce(sum(abs(amount)) FILTER (WHERE entry_type = 'CASH_OUT'), 0) AS cashout_amount
                FROM point_ledger
                WHERE created_at >= :from AND created_at < :to
                """).paramSource(period(from, to))
                .query((row, idx) -> new RefundSummary(
                        row.getLong("refund_count"), vnd(integer(row, "refund_amount")),
                        row.getLong("credit_count"), vnd(integer(row, "credit_amount")),
                        row.getLong("cashout_count"), vnd(integer(row, "cashout_amount"))))
                .single();
    }

    public List<StatusBreakdown> statusBreakdown(Instant from, Instant to) {
        return jdbc.sql("""
                SELECT status,
                       count(*) AS order_count,
                       coalesce(sum(payable_total), 0) AS payable_total,
                       coalesce(sum(merchandise_total - voucher_discount), 0) AS net_merchandise_total
                FROM orders
                WHERE placed_at >= :from AND placed_at < :to
                GROUP BY status
                """).paramSource(period(from, to))
                .query((row, idx) -> new StatusBreakdown(
                        OrderStatus.valueOf(row.getString("status")),
                        row.getLong("order_count"),
                        vnd(integer(row, "payable_total")),
                        vnd(integer(row, "net_merchandise_total"))))
                .list();
    }

    public List<RawDailyTrend> dailyTrend(Instant from, Instant to, ZoneId timezone) {
        return jdbc.sql("""
                WITH eligible AS (
                """ + COMPLETIONS + """
                ), dated AS (
                    SELECT id, (merchandise_total - voucher_discount) AS net_revenue, payable_total,
                           (completed_at AT TIME ZONE :tz)::date AS day
                    FROM eligible
                ), orders_by_day AS (
                    SELECT day, count(*) AS orders,
                           coalesce(sum(net_revenue), 0) AS net_revenue,
                           coalesce(sum(payable_total), 0) AS completed_value
                    FROM dated GROUP BY day
                ), items_by_day AS (
                    SELECT d.day, coalesce(sum(i.quantity::bigint), 0) AS units
                    FROM dated d JOIN order_items i ON i.order_id = d.id
                    GROUP BY d.day
                )
                SELECT o.day, o.orders, o.net_revenue, o.completed_value, coalesce(i.units, 0) AS units
                FROM orders_by_day o LEFT JOIN items_by_day i USING(day)
                ORDER BY o.day ASC
                """).paramSource(period(from, to).addValue("tz", timezone.getId()))
                .query((row, idx) -> new RawDailyTrend(
                        row.getObject("day", LocalDate.class),
                        row.getLong("orders"),
                        integer(row, "net_revenue"),
                        integer(row, "completed_value"),
                        integer(row, "units")))
                .list();
    }

    public RawProductPage products(AdminSalesStatisticsRequest request) {
        String sort = request.sort() == AdminSalesRequest.Sort.UNITS
                ? "units DESC, value DESC, product_id ASC" : "value DESC, units DESC, product_id ASC";
        return jdbc.sql("""
                WITH eligible AS (
                """ + COMPLETIONS + """
                ), linked AS (
                    SELECT i.id, i.product_id, i.product_name_snapshot, i.variant_sku_snapshot,
                           i.quantity, i.line_total, e.completed_at
                    FROM eligible e JOIN order_items i ON i.order_id = e.id
                    WHERE i.product_id IS NOT NULL
                ), sales AS (
                    SELECT product_id, sum(quantity::bigint) AS units, sum(line_total) AS value
                    FROM linked GROUP BY product_id
                ), latest AS (
                    SELECT DISTINCT ON (product_id) product_id, product_name_snapshot, variant_sku_snapshot
                    FROM linked ORDER BY product_id, completed_at DESC, id DESC
                ), filtered AS (
                    SELECT s.*, latest.product_name_snapshot, latest.variant_sku_snapshot, p.status
                    FROM sales s JOIN latest USING(product_id)
                    LEFT JOIN products p ON p.id = s.product_id
                    WHERE (CAST(:categoryId AS uuid) IS NULL OR p.category_id = :categoryId)
                      AND (CAST(:query AS text) IS NULL OR strpos(lower(latest.product_name_snapshot), lower(:query)) > 0)
                ), page AS (
                    SELECT * FROM filtered ORDER BY
                """ + sort + """
                    LIMIT :size OFFSET :offset
                )
                SELECT totals.total, page.*, inventory.stock
                FROM (SELECT count(*) AS total FROM filtered) totals
                LEFT JOIN page ON true
                LEFT JOIN LATERAL (
                    SELECT CASE WHEN count(v.id) = count(b.id) THEN sum(b.stock) END AS stock
                    FROM product_variants v LEFT JOIN inventory_balances b ON b.product_variant_id = v.id
                    WHERE v.product_id = page.product_id
                ) inventory ON true
                ORDER BY
                """ + sort)
                .paramSource(period(request.from(), request.to())
                        .addValue("size", request.size())
                        .addValue("offset", Math.multiplyExact(request.page(), request.size()))
                        .addValue("categoryId", request.categoryId(), java.sql.Types.OTHER)
                        .addValue("query", request.query(), java.sql.Types.VARCHAR))
                .query(rows -> {
                    List<RawProduct> items = new ArrayList<>();
                    long total = 0;
                    while (rows.next()) {
                        total = rows.getLong("total");
                        UUID id = rows.getObject("product_id", UUID.class);
                        if (id != null) {
                            items.add(new RawProduct(
                                    id,
                                    rows.getString("product_name_snapshot"),
                                    rows.getString("variant_sku_snapshot"),
                                    rows.getString("status"),
                                    integer(rows, "stock"),
                                    integer(rows, "units"),
                                    integer(rows, "value")));
                        }
                    }
                    return new RawProductPage(List.copyOf(items), total);
                });
    }

    private static MapSqlParameterSource period(Instant from, Instant to) {
        return new MapSqlParameterSource()
                .addValue("from", from.atOffset(ZoneOffset.UTC))
                .addValue("to", to.atOffset(ZoneOffset.UTC));
    }

    private static BigInteger integer(ResultSet row, String column) throws SQLException {
        var value = row.getBigDecimal(column);
        return value == null ? null : value.toBigIntegerExact();
    }

    private static SellingPrice vnd(BigInteger amount) {
        return new SellingPrice(amount == null ? BigInteger.ZERO : amount, "VND");
    }
}
