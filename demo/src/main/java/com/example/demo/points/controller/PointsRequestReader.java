package com.example.demo.points.controller;

import com.example.demo.points.exception.PointsRequestException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Strict parsing for the points endpoints. */
@Component
public class PointsRequestReader {
    public static final int MAX_NOTE = 500;
    private static final int MAX_BYTES = 8 * 1024;
    private final JsonMapper json = JsonMapper.builder(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    public record CashOut(long amountVnd, String note) {}
    public record PageRequest(int page, int size) {}

    PageRequest page(HttpServletRequest request) {
        noBody(request);
        request.getParameterMap().forEach((key, values) -> {
            if (!Set.of("page", "size").contains(key) || values.length != 1) throw invalid();
        });
        int page = integer(request.getParameter("page"), 0);
        int size = integer(request.getParameter("size"), 20);
        if (size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) throw invalid();
        return new PageRequest(page, size);
    }

    void noQuery(HttpServletRequest request) {
        if (request.getQueryString() != null && !request.getQueryString().isEmpty()
                || !request.getParameterMap().isEmpty()) throw invalid();
    }

    void noInput(HttpServletRequest request) {
        noQuery(request);
        noBody(request);
    }

    long id(String value) {
        if (!value.matches("[1-9][0-9]{0,18}")) throw invalid();
        try { return Long.parseLong(value); } catch (NumberFormatException failure) { throw invalid(); }
    }

    String key(HttpServletRequest request) {
        var keys = java.util.Collections.list(request.getHeaders("Idempotency-Key"));
        if (keys.size() != 1 || !keys.getFirst().matches("[A-Za-z0-9_-]{16,128}")) throw invalid();
        return keys.getFirst();
    }

    CashOut cashOut(HttpServletRequest request) {
        noQuery(request);
        String type = request.getContentType();
        if (type == null || !type.toLowerCase(java.util.Locale.ROOT).startsWith("application/json")) throw invalid();
        try {
            byte[] body = request.getInputStream().readNBytes(MAX_BYTES + 1);
            if (body.length == 0 || body.length > MAX_BYTES) throw invalid();
            var input = json.readTree(body);
            if (!input.isObject() || input.size() != 2) throw invalid();
            var amount = input.path("amountVnd");
            var note = input.path("note");
            if (!amount.isIntegralNumber() || !amount.canConvertToLong() || !note.isString()) throw invalid();
            // The shape is valid. A bad value is a 422, never a partly applied request.
            long value = amount.asLong();
            String text = note.asString().strip();
            if (value <= 0 || text.isEmpty() || text.codePointCount(0, text.length()) > MAX_NOTE
                    || text.indexOf(0) >= 0) throw new PointsRequestException(422, "Cash-out amount or note is invalid");
            return new CashOut(value, text);
        } catch (JacksonException | IOException failure) {
            throw invalid();
        }
    }

    private void noBody(HttpServletRequest request) {
        try {
            if (request.getInputStream().read() != -1) throw invalid();
        } catch (IOException failure) {
            throw invalid();
        }
    }

    private static int integer(String value, int fallback) {
        if (value == null) return fallback;
        if (!value.matches("0|[1-9][0-9]{0,9}")) throw invalid();
        try { return Integer.parseInt(value); } catch (NumberFormatException failure) { throw invalid(); }
    }

    private static PointsRequestException invalid() {
        return new PointsRequestException(400, "Invalid points request");
    }
}
