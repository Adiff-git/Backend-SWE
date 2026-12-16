package com.example.demo.checkout.controller;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.exception.InvalidCheckoutRequestException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.json.JsonFactory;

@Component
@RequiredArgsConstructor
public class CheckoutRequestReader {
    private final Validator validator;
    private final JsonFactory json = JsonFactory.builder().build();

    public String readKey(HttpServletRequest request) {
        if (request.getQueryString() != null && !request.getQueryString().isEmpty() || !request.getParameterMap().isEmpty())
            throw new InvalidCheckoutRequestException();
        java.util.List<String> keys = Collections.list(request.getHeaders("Idempotency-Key"));
        if (keys.size() != 1 || !keys.getFirst().matches("[A-Za-z0-9_-]{16,128}")) throw new InvalidCheckoutRequestException();
        return keys.getFirst();
    }

    public CheckoutRequest readRequest(HttpServletRequest request) throws HttpMediaTypeNotSupportedException {
        byte[] body;
        try { body = request.getInputStream().readAllBytes(); }
        catch (IOException invalid) { throw new InvalidCheckoutRequestException(); }
        if (body.length == 0) throw new InvalidCheckoutRequestException();
        requireJson(request.getContentType());
        CheckoutRequest result;
        try (JsonParser parser = json.createParser(body)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) throw new InvalidCheckoutRequestException();
            Long addressId = null;
            Long paymentMethodId = null;
            String note = null;
            java.math.BigDecimal points = null;
            Set<String> fields = new HashSet<>();
            while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
                String name = parser.currentName();
                if (!fields.add(name)) throw new InvalidCheckoutRequestException();
                JsonToken value = parser.nextToken();
                switch (name) {
                    case "addressId" -> addressId = positiveId(parser, value);
                    case "paymentMethodId" -> paymentMethodId = positiveId(parser, value);
                    case "note" -> {
                        if (value == JsonToken.VALUE_STRING) note = parser.getString();
                        else if (value != JsonToken.VALUE_NULL) throw new InvalidCheckoutRequestException();
                    }
                    case "pointsToUse" -> {
                        if (value == JsonToken.VALUE_NUMBER_INT || value == JsonToken.VALUE_NUMBER_FLOAT) points = parser.getDecimalValue();
                        else if (value != JsonToken.VALUE_NULL) throw new InvalidCheckoutRequestException();
                    }
                    default -> throw new InvalidCheckoutRequestException();
                }
            }
            if (parser.currentToken() != JsonToken.END_OBJECT || parser.nextToken() != null)
                throw new InvalidCheckoutRequestException();
            result = new CheckoutRequest(addressId, paymentMethodId, note, points);
        } catch (InvalidCheckoutRequestException invalid) {
            throw invalid;
        } catch (RuntimeException invalid) {
            throw new InvalidCheckoutRequestException();
        }
        if (!validator.validate(result).isEmpty() || !result.hasValidNote()) throw new InvalidCheckoutRequestException();
        return result;
    }

    private Long positiveId(JsonParser parser, JsonToken token) {
        if (token != JsonToken.VALUE_NUMBER_INT || !parser.getString().matches("[1-9][0-9]*"))
            throw new InvalidCheckoutRequestException();
        return Long.valueOf(parser.getString());
    }

    private void requireJson(String value) throws HttpMediaTypeNotSupportedException {
        if (value != null) {
            try {
                MediaType type = MediaType.parseMediaType(value);
                if ("application".equals(type.getType()) && !type.isWildcardSubtype()
                        && ("json".equals(type.getSubtype()) || type.getSubtype().endsWith("+json"))) return;
            } catch (IllegalArgumentException invalid) { /* Same safe415 for malformed media. */ }
        }
        throw new HttpMediaTypeNotSupportedException("Checkout requires JSON media type");
    }
}
