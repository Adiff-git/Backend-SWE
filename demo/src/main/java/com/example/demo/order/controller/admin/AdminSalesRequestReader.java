package com.example.demo.order.controller.admin;

import com.example.demo.order.dto.request.AdminSalesRequest;
import com.example.demo.order.dto.request.AdminSalesRequest.Sort;
import com.example.demo.order.dto.request.AdminSalesStatisticsRequest;
import com.example.demo.order.exception.InvalidSalesRequestException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class AdminSalesRequestReader {
    private static final Set<String> PARAMETERS = Set.of("from", "to", "page", "size", "sort", "categoryId", "q");
    private static final Set<String> STATISTICS_PARAMETERS = Set.of(
            "from", "to", "page", "size", "sort", "categoryId", "q", "timezone", "compare");
    private static final Instant FIRST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LIMIT = Instant.parse("+10000-01-01T00:00:00Z");

    public AdminSalesRequest read(HttpServletRequest request, Instant now) {
        rejectBody(request);
        request.getParameterMap().forEach((name, values) -> {
            if (!PARAMETERS.contains(name) || values.length != 1) throw invalid();
        });
        return parseCommon(request, now);
    }

    public AdminSalesStatisticsRequest readStatistics(HttpServletRequest request, Instant now) {
        rejectBody(request);
        request.getParameterMap().forEach((name, values) -> {
            if (!STATISTICS_PARAMETERS.contains(name) || values.length != 1) throw invalid();
        });
        AdminSalesRequest base = parseCommon(request, now);
        try {
            String tz = request.getParameter("timezone");
            ZoneId zone = tz == null ? ZoneOffset.UTC : ZoneId.of(tz);
            String cmp = request.getParameter("compare");
            boolean compare = switch (cmp == null ? "true" : cmp) {
                case "true" -> true;
                case "false" -> false;
                default -> throw invalid();
            };
            return new AdminSalesStatisticsRequest(base.from(), base.to(), base.page(), base.size(),
                    base.sort(), base.categoryId(), base.query(), zone, compare);
        } catch (DateTimeException exception) {
            throw invalid();
        }
    }

    private AdminSalesRequest parseCommon(HttpServletRequest request, Instant now) {

        try {
            String start = request.getParameter("from");
            String end = request.getParameter("to");
            if ((start == null) != (end == null)) throw invalid();
            Instant from = start == null ? now.truncatedTo(ChronoUnit.DAYS).minus(29, ChronoUnit.DAYS) : instant(start);
            Instant to = end == null ? now : instant(end);
            if (!from.isBefore(to) || ChronoUnit.DAYS.between(from.atOffset(ZoneOffset.UTC).toLocalDate(),
                    to.minusNanos(1).atOffset(ZoneOffset.UTC).toLocalDate()) >= 366) throw invalid();

            int page = integer(request.getParameter("page"), 0);
            int size = integer(request.getParameter("size"), 20);
            if (size < 1 || size > 100 || (long) page * size > 10_000) throw invalid();

            String sorting = request.getParameter("sort");
            Sort sort = switch (sorting == null ? "units" : sorting) {
                case "units" -> Sort.UNITS;
                case "value" -> Sort.VALUE;
                default -> throw invalid();
            };
            String category = request.getParameter("categoryId");
            UUID categoryId = category == null ? null : UUID.fromString(category);
            if (categoryId != null && !categoryId.toString().equalsIgnoreCase(category)) throw invalid();

            String query = request.getParameter("q");
            if (query != null && (query.isBlank() || query.codePointCount(0, query.length()) > 100
                    || query.codePoints().anyMatch(Character::isISOControl))) throw invalid();
            return new AdminSalesRequest(from, to, page, size, sort, categoryId, query);
        } catch (IllegalArgumentException | DateTimeParseException exception) {
            throw invalid();
        }
    }

    private static Instant instant(String raw) {
        Instant parsed = OffsetDateTime.parse(raw).toInstant();
        if (parsed.isBefore(FIRST) || !parsed.isBefore(LIMIT)
                || !parsed.equals(parsed.truncatedTo(ChronoUnit.MICROS))) throw invalid();
        return parsed;
    }

    private static int integer(String raw, int fallback) {
        if (raw == null) return fallback;
        if (!raw.matches("0|[1-9][0-9]{0,9}")) throw invalid();
        return Integer.parseInt(raw);
    }

    private static void rejectBody(HttpServletRequest request) {
        try {
            if (request.getInputStream().read() != -1) throw invalid();
        } catch (IOException exception) {
            throw invalid();
        }
    }

    private static InvalidSalesRequestException invalid() {
        return new InvalidSalesRequestException();
    }
}
