package com.example.demo.user.controller.admin;

import com.example.demo.user.dto.request.AdminCustomerFilter;
import com.example.demo.user.dto.request.AdminCustomerStatusCommand;
import com.example.demo.user.dto.request.CustomerReactivation;
import com.example.demo.user.dto.request.CustomerSuspension;
import com.example.demo.user.enums.AccountStatus;
import com.example.demo.user.exception.AdminCustomerException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Component
public class AdminCustomerRequestReader {
    private static final int MAX_BYTES = 16 * 1024;
    private static final Set<String> FILTERS = Set.of("page", "size", "sort", "id", "username", "email",
            "displayName", "phone", "status", "from", "to");
    private static final Instant FIRST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LIMIT = Instant.parse("+10000-01-01T00:00:00Z");
    private final JsonMapper json = JsonMapper.builder(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    AdminCustomerFilter filter(HttpServletRequest request) {
        noBody(request);
        request.getParameterMap().forEach((key, values) -> {
            if (!FILTERS.contains(key) || values.length != 1) throw invalid();
        });
        try {
            int page = integer(request.getParameter("page"), 0);
            int size = integer(request.getParameter("size"), 20);
            String sort = request.getParameter("sort");
            String status = request.getParameter("status");
            String id = request.getParameter("id");
            Instant from = date(request.getParameter("from"));
            Instant to = date(request.getParameter("to"));
            if (size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE
                    || sort != null && !Set.of("newest", "oldest").contains(sort)
                    || from != null && to != null && !from.isBefore(to)) throw invalid();
            return new AdminCustomerFilter(page, size, "oldest".equals(sort), id == null ? null : id(id),
                    text(request, "username", 50), text(request, "email", 254), text(request, "displayName", 100),
                    text(request, "phone", 20), status == null ? null : AccountStatus.valueOf(status), from, to);
        } catch (IllegalArgumentException | DateTimeParseException failure) {
            throw invalid();
        }
    }

    AdminCustomerStatusCommand status(HttpServletRequest request) {
        noQuery(request);
        try {
            byte[] body = request.getInputStream().readNBytes(MAX_BYTES + 1);
            if (body.length == 0 || body.length > MAX_BYTES) throw invalid();
            var input = json.readTree(body);
            var status = input.path("status");
            if (!input.isObject() || input.size() != 3 || !status.isString()) throw invalid();
            return switch (status.asString()) {
                case "SUSPENDED" -> {
                    var reason = input.path("reason");
                    var note = input.path("internalNote");
                    if (!reason.isString() || !note.isString()) throw invalid();
                    yield new CustomerSuspension(reason.asString(), note.asString());
                }
                case "ACTIVE" -> {
                    var attestation = input.path("identityVerified");
                    var reference = input.path("verificationCaseReference");
                    if (!attestation.isBoolean() || !reference.isString()) throw invalid();
                    yield new CustomerReactivation(attestation.asBoolean(), reference.asString());
                }
                default -> throw invalid();
            };
        } catch (JacksonException | IOException failure) {
            throw invalid();
        }
    }

    long id(String value) {
        if (!value.matches("[1-9][0-9]{0,18}")) throw invalid();
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException failure) {
            throw invalid();
        }
    }

    void noQuery(HttpServletRequest request) {
        if (request.getQueryString() != null && !request.getQueryString().isEmpty()
                || !request.getParameterMap().isEmpty()) throw invalid();
    }

    void noBody(HttpServletRequest request) {
        try {
            if (request.getInputStream().read() != -1) throw invalid();
        } catch (IOException failure) {
            throw invalid();
        }
    }

    private static String text(HttpServletRequest request, String field, int max) {
        String value = request.getParameter(field);
        if (value != null && (value.isBlank() || value.indexOf(0) >= 0
                || value.codePointCount(0, value.length()) > max)) throw invalid();
        return value;
    }

    private static Instant date(String value) {
        if (value == null) return null;
        Instant parsed = Instant.parse(value);
        if (!parsed.equals(parsed.truncatedTo(ChronoUnit.MICROS))
                || parsed.isBefore(FIRST) || !parsed.isBefore(LIMIT)) throw invalid();
        return parsed;
    }

    private static int integer(String value, int fallback) {
        if (value == null) return fallback;
        if (!value.matches("0|[1-9][0-9]{0,9}")) throw invalid();
        return Integer.parseInt(value);
    }

    private static AdminCustomerException invalid() {
        return new AdminCustomerException(400, "Invalid customer management request");
    }
}
