package com.example.demo.voucher.repository;

import com.example.demo.voucher.dto.request.AdminVoucherDefinition;
import com.example.demo.voucher.dto.response.AdminVoucherResponse;
import com.example.demo.voucher.dto.response.AdminVoucherResponse.Sort;
import com.example.demo.voucher.dto.response.AdminVoucherResponse.Status;
import com.example.demo.voucher.entity.VoucherDiscountType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AdminVoucherRepository {
    private static final String STATE = """
        CASE WHEN NOT enabled THEN 'DISABLED'
             WHEN valid_from > :now THEN 'SCHEDULED'
             WHEN valid_until <= :now THEN 'EXPIRED'
             WHEN redeemed_count >= global_usage_limit THEN 'EXHAUSTED'
             ELSE 'ACTIVE' END
        """;
    private static final String COLUMNS = """
        code,title,description,discount_type,discount_value,minimum_subtotal,maximum_discount,
        valid_from,valid_until,global_usage_limit,per_customer_usage_limit,enabled,claimable_by_code,category_id
        """;
    private static final String VALUES = """
        :code,:title,:description,:type,:value,:minimum,:maximum,
        :starts,:ends,:globalLimit,:customerLimit,:enabled,:claimable,:category
        """;
    private static final String SELECT = "SELECT v.*, " + STATE + " AS status, "
            + "(SELECT COUNT(*) FROM voucher_entitlements e WHERE e.voucher_id=v.id) AS grant_count FROM vouchers v";
    private final JdbcClient jdbc;

    public Optional<AdminVoucherResponse> find(long id, Instant now) {
        return jdbc.sql(SELECT + " WHERE v.id=:id").param("id", id).param("now", utc(now))
                .query(this::map).optional();
    }

    public AdminVoucherResponse.Page list(String query, VoucherDiscountType type, Status status, Sort sort,
            Pageable page, Instant now) {
        StringBuilder filter = new StringBuilder(" WHERE TRUE");
        MapSqlParameterSource parameters = new MapSqlParameterSource("now", utc(now));
        if (query != null && !query.isBlank()) {
            filter.append(" AND (STRPOS(LOWER(code),LOWER(:query))>0 OR STRPOS(LOWER(title),LOWER(:query))>0)");
            parameters.addValue("query", query.strip());
        }
        if (type != null) {
            filter.append(" AND discount_type=:filterType");
            parameters.addValue("filterType", type.name());
        }
        if (status != null) {
            filter.append(" AND (").append(STATE).append(")=:status");
            parameters.addValue("status", status.name());
        }
        String order = switch (sort) {
            case NEWEST -> "id DESC";
            case OLDEST -> "id ASC";
            case CODE_ASC -> "code ASC,id ASC";
            case CODE_DESC -> "code DESC,id DESC";
        };
        long total = jdbc.sql("SELECT COUNT(*) FROM vouchers" + filter).paramSource(parameters).query(Long.class).single();
        parameters.addValue("size", page.getPageSize()).addValue("offset", page.getOffset());
        List<AdminVoucherResponse> items = jdbc.sql(SELECT + filter + " ORDER BY " + order + " LIMIT :size OFFSET :offset")
                .paramSource(parameters).query(this::map).list();
        long pages = total / page.getPageSize() + (total % page.getPageSize() == 0 ? 0 : 1);
        return new AdminVoucherResponse.Page(items, page.getPageNumber(), page.getPageSize(), total, pages);
    }

    public long insert(AdminVoucherDefinition definition) {
        return jdbc.sql("INSERT INTO vouchers (" + COLUMNS + ") VALUES (" + VALUES + ") RETURNING id")
                .paramSource(bindings(definition)).query(Long.class).single();
    }

    public void update(long id, AdminVoucherDefinition definition) {
        jdbc.sql("UPDATE vouchers SET (" + COLUMNS + ")=(" + VALUES + ") WHERE id=:id")
                .paramSource(bindings(definition).addValue("id", id)).update();
    }

    public void updateMetadata(long id, AdminVoucherDefinition definition) {
        jdbc.sql("UPDATE vouchers SET title=:title, description=:description, claimable_by_code=:claimable WHERE id=:id")
                .param("title", definition.getTitle()).param("description", definition.getDescription())
                .param("claimable", definition.getClaimableByCode()).param("id", id).update();
    }

    public void setEnabled(long id, boolean enabled) {
        jdbc.sql("UPDATE vouchers SET enabled=:enabled WHERE id=:id")
                .param("enabled", enabled).param("id", id).update();
    }

    public boolean categoryExists(java.util.UUID id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM categories WHERE id=:id)").param("id", id).query(Boolean.class).single();
    }

    public boolean hasGrant(long voucherId, long customerId) {
        return jdbc.sql("""
            SELECT EXISTS (SELECT 1 FROM voucher_entitlements WHERE voucher_id=:voucher AND customer_id=:customer)
            """).param("voucher", voucherId).param("customer", customerId).query(Boolean.class).single();
    }

    public long issue(long voucherId, long customerId, Instant at) {
        jdbc.sql("""
            INSERT INTO voucher_customer_usages(voucher_id,customer_id) VALUES (:voucher,:customer)
            ON CONFLICT (voucher_id,customer_id) DO NOTHING
            """).param("voucher", voucherId).param("customer", customerId).update();
        return jdbc.sql("""
            INSERT INTO voucher_entitlements(voucher_customer_usage_id,voucher_id,customer_id,granted_at)
            SELECT id,voucher_id,customer_id,:at FROM voucher_customer_usages
            WHERE voucher_id=:voucher AND customer_id=:customer RETURNING id
            """).param("voucher", voucherId).param("customer", customerId).param("at", utc(at))
                .query(Long.class).single();
    }

    private MapSqlParameterSource bindings(AdminVoucherDefinition value) {
        return new MapSqlParameterSource("code", value.getCode()).addValue("title", value.getTitle())
                .addValue("description", value.getDescription()).addValue("type", value.getDiscountType().name())
                .addValue("value", value.getDiscountValue()).addValue("minimum", value.getMinimumSubtotal())
                .addValue("maximum", value.getMaximumDiscount())
                .addValue("starts", utc(value.getValidFrom()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("ends", utc(value.getValidUntil()), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("globalLimit", value.getGlobalUsageLimit()).addValue("customerLimit", value.getPerCustomerUsageLimit())
                .addValue("enabled", value.getEnabled())
                .addValue("claimable", value.getClaimableByCode())
                .addValue("category", value.getCategoryId(), Types.OTHER);
    }

    private AdminVoucherResponse map(ResultSet row, int number) throws SQLException {
        Long limit = row.getObject("global_usage_limit", Long.class);
        long redeemed = row.getLong("redeemed_count");
        AdminVoucherDefinition definition = new AdminVoucherDefinition(row.getString("code"), row.getString("title"),
                row.getString("description"), VoucherDiscountType.valueOf(row.getString("discount_type")),
                row.getBigDecimal("discount_value"), row.getBigDecimal("minimum_subtotal"), row.getBigDecimal("maximum_discount"),
                instant(row, "valid_from"), instant(row, "valid_until"), limit,
                row.getObject("per_customer_usage_limit", Long.class), row.getBoolean("enabled"),
                row.getBoolean("claimable_by_code"), row.getObject("category_id", java.util.UUID.class));
        return new AdminVoucherResponse(row.getLong("id"), definition, Status.valueOf(row.getString("status")),
                redeemed, limit == null ? null : limit - redeemed, row.getLong("grant_count"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
