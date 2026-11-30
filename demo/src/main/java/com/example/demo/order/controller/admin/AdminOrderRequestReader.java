package com.example.demo.order.controller.admin;

import com.example.demo.order.dto.request.AdminOrderFilter;
import com.example.demo.order.dto.request.AdminOrderStatusRequest;
import com.example.demo.order.dto.request.CancelOrderRequest;
import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.exception.InvalidOrderRequestException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class AdminOrderRequestReader {
    private static final int MAX_COMMAND_BYTES = 16 * 1024;
    private static final Set<String> LIST_PARAMETERS = Set.of("page", "size", "status", "orderNumber", "from", "to", "sort");
    private final JsonMapper json = JsonMapper.builder(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    public AdminOrderFilter filter(HttpServletRequest request) {
        request.getParameterMap().forEach((name, values) -> {
            if (!LIST_PARAMETERS.contains(name) || values.length != 1) throw new InvalidOrderRequestException();
        });
        try {
            String status = request.getParameter("status");
            String sort = request.getParameter("sort");
            return new AdminOrderFilter(number(request.getParameter("page"), 0), number(request.getParameter("size"), 20),
                    status == null ? null : OrderStatus.valueOf(status), request.getParameter("orderNumber"),
                    instant(request.getParameter("from")), instant(request.getParameter("to")), sort == null ? "newest" : sort);
        } catch (IllegalArgumentException | DateTimeParseException invalid) {
            throw new InvalidOrderRequestException();
        }
    }

    public AdminOrderStatusRequest status(HttpServletRequest request) {
        try {
            byte[] body = request.getInputStream().readNBytes(MAX_COMMAND_BYTES + 1);
            if (body.length == 0 || body.length > MAX_COMMAND_BYTES) throw new InvalidOrderRequestException();
            return status(body);
        } catch (IOException failure) {
            throw new InvalidOrderRequestException();
        }
    }

    AdminOrderStatusRequest status(byte[] body) {
        try {
            JsonNode value = json.readTree(body);
            JsonNode status = value.path("status");
            JsonNode reason = value.path("reason");
            if (!value.isObject() || !status.isString() || value.size() != (reason.isMissingNode() ? 1 : 2)
                    || (!reason.isMissingNode() && !reason.isNull() && !reason.isString())) {
                throw new InvalidOrderRequestException();
            }
            OrderStatus target = OrderStatus.valueOf(status.asString());
            if (target == OrderStatus.COMPLETED && !reason.isMissingNode()) throw new InvalidOrderRequestException();
            return new AdminOrderStatusRequest(target, new CancelOrderRequest(reason.isString() ? reason.asString() : null));
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException invalid) {
            throw new InvalidOrderRequestException();
        }
    }

    private static int number(String value, int fallback) {
        if (value == null) return fallback;
        if (!value.matches("0|[1-9][0-9]{0,9}")) throw new InvalidOrderRequestException();
        return Integer.parseInt(value);
    }

    private static Instant instant(String value) {
        return value == null ? null : Instant.parse(value);
    }
}
