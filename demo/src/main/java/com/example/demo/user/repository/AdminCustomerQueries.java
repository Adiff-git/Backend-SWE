package com.example.demo.user.repository;

import com.example.demo.user.dto.request.AdminCustomerFilter;
import com.example.demo.user.dto.request.CustomerSuspension;
import com.example.demo.user.dto.response.AdminCustomerResponse.Detail;
import com.example.demo.user.dto.response.AdminCustomerResponse.Page;
import com.example.demo.user.dto.response.AdminCustomerResponse.Summary;
import com.example.demo.user.enums.AccountStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AdminCustomerQueries {
    private static final String CUSTOMER = """
            FROM users u
            WHERE EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                          WHERE ur.user_id=u.id AND r.name='USER')
            AND NOT EXISTS (
                SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                LEFT JOIN role_permissions rp ON rp.role_id=r.id
                LEFT JOIN permissions p ON p.id=rp.permission_id
                WHERE ur.user_id=u.id AND (r.name='ADMIN' OR p.name='ROLE_ADMIN')
            )
            """;
    private static final String SUMMARY = "SELECT u.id,u.username,u.display_name,u.email,u.account_status,u.joined_at ";
    private final JdbcClient jdbc;

    public Page list(AdminCustomerFilter filter) {
        var where = new StringBuilder(CUSTOMER);
        var bindings = new MapSqlParameterSource();
        append(where, bindings, "id", "u.id = :id", filter.id());
        append(where, bindings, "username", "u.username_key = lower(:username)", filter.username());
        append(where, bindings, "email", "u.email_key = lower(:email)", filter.email());
        append(where, bindings, "displayName", "u.display_name = :displayName", filter.displayName());
        append(where, bindings, "phone", "u.phone_number = :phone", filter.phone());
        append(where, bindings, "status", "u.account_status = :status", filter.status() == null ? null : filter.status().name());
        append(where, bindings, "from", "u.joined_at >= :from", utc(filter.from()));
        append(where, bindings, "to", "u.joined_at < :to", utc(filter.to()));

        long total = jdbc.sql("SELECT count(*) " + where).paramSource(bindings).query(Long.class).single();
        int offset = Math.multiplyExact(filter.page(), filter.size());
        long pages = total / filter.size() + (total % filter.size() == 0 ? 0 : 1);
        String direction = filter.oldest() ? " ASC" : " DESC";
        List<Summary> items = offset >= total ? List.of() : jdbc.sql(SUMMARY + where
                + " ORDER BY u.joined_at" + direction + ",u.id" + direction + " LIMIT :size OFFSET :offset")
                .paramSource(bindings.addValue("size", filter.size()).addValue("offset", offset))
                .query((row, index) -> new Summary(row.getLong("id"), row.getString("username"),
                        row.getString("display_name"), row.getString("email"), status(row), instant(row, "joined_at")))
                .list();
        return new Page(items, filter.page(), filter.size(), total, pages);
    }

    public Optional<Detail> detail(long id) {
        return jdbc.sql(SUMMARY + ",u.phone_number,u.email_verified_at " + CUSTOMER + " AND u.id=:id")
                .param("id", id).query((row, index) -> new Detail(row.getLong("id"), row.getString("username"),
                        row.getString("display_name"), row.getString("email"), row.getString("phone_number"),
                        status(row), instant(row, "joined_at"), instant(row, "email_verified_at"))).optional();
    }

    public boolean isCustomer(long id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 " + CUSTOMER + " AND u.id=:id)")
                .param("id", id).query(Boolean.class).single();
    }

    public void recordSuspension(long actor, long id, Instant at, CustomerSuspension command) {
        jdbc.sql("""
                INSERT INTO admin_customer_suspensions(customer_id, actor_user_id, suspended_at, reason, internal_note)
                VALUES (:id,:actor,:at,:reason,:note)
                """).param("id", id).param("actor", actor).param("at", utc(at))
                .param("reason", command.reason()).param("note", command.internalNote()).update();
    }

    public boolean reactivationCaseUsed(long id, String reference) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM admin_customer_reactivations
                    WHERE customer_id=:id AND verification_case_reference=:reference)
                """).param("id", id).param("reference", reference).query(Boolean.class).single();
    }

    public void recordReactivation(long actor, long id, Instant at, String reference) {
        jdbc.sql("""
                INSERT INTO admin_customer_reactivations(customer_id, actor_user_id, previous_status,
                    new_status, verification_case_reference, reactivated_at)
                VALUES (:id,:actor,'SUSPENDED','ACTIVE',:reference,:at)
                """).param("id", id).param("actor", actor).param("at", utc(at))
                .param("reference", reference).update();
    }

    private static void append(StringBuilder where, MapSqlParameterSource bindings, String name,
            String predicate, Object value) {
        if (value == null) return;
        where.append(" AND ").append(predicate);
        bindings.addValue(name, value);
    }

    private static AccountStatus status(ResultSet row) throws SQLException {
        return AccountStatus.valueOf(row.getString("account_status"));
    }

    private static Instant instant(ResultSet row, String name) throws SQLException {
        OffsetDateTime time = row.getObject(name, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }

    private static OffsetDateTime utc(Instant time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }
}
