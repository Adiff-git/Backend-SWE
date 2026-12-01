package com.example.demo.order.repository;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.order.dto.request.AdminSalesRequest;
import com.example.demo.order.dto.response.AdminSalesOverview.Product;
import com.example.demo.order.dto.response.AdminSalesOverview.ProductPage;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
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
public class AdminSalesQueries {
    private static final String COMPLETIONS = """
            SELECT id, completed_at, payable_total
            FROM orders WHERE status='COMPLETED' AND completed_at >= :from AND completed_at < :to
            """;
    private final JdbcClient jdbc;

    public record Events(long placed, long cancelled) {}
    public record CompletionDay(LocalDate date, long orders, BigInteger value, BigInteger units,
            BigInteger unlinkedUnits, BigInteger unlinkedValue) {}

    public Events events(AdminSalesRequest request) {
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM orders WHERE placed_at >= :from AND placed_at < :to) AS placed,
                       (SELECT count(*) FROM orders WHERE status='CANCELLED'
                           AND cancelled_at >= :from AND cancelled_at < :to) AS cancelled
                """).paramSource(period(request))
                .query((row, index) -> new Events(row.getLong("placed"), row.getLong("cancelled"))).single();
    }

    public List<CompletionDay> completions(AdminSalesRequest request) {
        return jdbc.sql("""
                WITH eligible AS (
                """ + COMPLETIONS + """
                ), dated AS (
                    SELECT id, payable_total, (completed_at AT TIME ZONE 'UTC')::date AS day
                    FROM eligible
                ), orders_by_day AS (
                    SELECT day, count(*) AS orders, sum(payable_total) AS value
                    FROM dated GROUP BY day
                ), items_by_day AS (
                    SELECT d.day, sum(i.quantity::bigint) AS units,
                           sum(i.quantity::bigint) FILTER (WHERE i.product_id IS NULL) AS unlinked_units,
                           sum(i.line_total) FILTER (WHERE i.product_id IS NULL) AS unlinked_value
                    FROM dated d JOIN order_items i ON i.order_id=d.id GROUP BY d.day
                )
                SELECT o.day, o.orders, o.value, coalesce(i.units,0) AS units,
                       coalesce(i.unlinked_units,0) AS unlinked_units, coalesce(i.unlinked_value,0) AS unlinked_value
                FROM orders_by_day o LEFT JOIN items_by_day i USING(day)
                """).paramSource(period(request))
                .query((row, index) -> new CompletionDay(row.getObject("day", LocalDate.class), row.getLong("orders"),
                        integer(row, "value"), integer(row, "units"),
                        integer(row, "unlinked_units"), integer(row, "unlinked_value"))).list();
    }

    public ProductPage products(AdminSalesRequest request) {
        String sort = request.sort() == AdminSalesRequest.Sort.UNITS
                ? "units DESC, value DESC, product_id ASC" : "value DESC, units DESC, product_id ASC";
        return jdbc.sql("""
                WITH eligible AS (
                """ + COMPLETIONS + """
                ), linked AS (
                    SELECT i.id, i.product_id, i.product_name_snapshot, i.quantity, i.line_total, e.completed_at
                    FROM eligible e JOIN order_items i ON i.order_id=e.id
                    WHERE i.product_id IS NOT NULL
                ), sales AS (
                    SELECT product_id, sum(quantity::bigint) AS units, sum(line_total) AS value
                    FROM linked GROUP BY product_id
                ), latest AS (
                    SELECT DISTINCT ON (product_id) product_id, product_name_snapshot
                    FROM linked ORDER BY product_id, completed_at DESC, id DESC
                ), filtered AS (
                    SELECT s.*, latest.product_name_snapshot, p.status
                    FROM sales s JOIN latest USING(product_id)
                    LEFT JOIN products p ON p.id=s.product_id
                    WHERE (CAST(:categoryId AS uuid) IS NULL OR p.category_id=:categoryId)
                      AND (CAST(:query AS text) IS NULL OR strpos(lower(latest.product_name_snapshot),lower(:query)) > 0)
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
                    FROM product_variants v LEFT JOIN inventory_balances b ON b.product_variant_id=v.id
                    WHERE v.product_id=page.product_id
                ) inventory ON true
                ORDER BY
                """ + sort).paramSource(period(request).addValue("size", request.size())
                .addValue("offset", Math.multiplyExact(request.page(), request.size()))
                .addValue("categoryId", request.categoryId(), java.sql.Types.OTHER)
                .addValue("query", request.query(), java.sql.Types.VARCHAR))
                .query(productPageFor(request));
    }

    private org.springframework.jdbc.core.ResultSetExtractor<ProductPage> productPageFor(AdminSalesRequest request) {
        return rows -> {
            List<Product> products = new ArrayList<>();
            long total = 0;
            while (rows.next()) {
                total = rows.getLong("total");
                UUID id = rows.getObject("product_id", UUID.class);
                if (id != null) {
                    products.add(new Product(id, rows.getString("product_name_snapshot"), rows.getString("status"),
                            integer(rows, "stock"), integer(rows, "units"), new SellingPrice(integer(rows, "value"), "VND")));
                }
            }
            long pages = total / request.size() + (total % request.size() == 0 ? 0 : 1);
            return new ProductPage(List.copyOf(products), request.page(), request.size(), total, pages);
        };
    }

    private static MapSqlParameterSource period(AdminSalesRequest request) {
        return new MapSqlParameterSource().addValue("from", request.from().atOffset(ZoneOffset.UTC))
                .addValue("to", request.to().atOffset(ZoneOffset.UTC));
    }

    private static BigInteger integer(ResultSet row, String column) throws SQLException {
        var value = row.getBigDecimal(column);
        return value == null ? null : value.toBigIntegerExact();
    }
}
