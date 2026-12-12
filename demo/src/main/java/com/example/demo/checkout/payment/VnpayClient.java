package com.example.demo.checkout.payment;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * VNPAY PAY URL signing, callback verification and the read-only {@code querydr} call.
 * The signing profile is confirmed in the sandbox: sorted keys, form-encoded values, HMAC-SHA512, hex.
 * The refund command is deliberately not implemented: every refund is a points credit. No method here
 * touches the database, and {@link #query} must run outside any transaction.
 */
@Component
@EnableConfigurationProperties(VnpayProperties.class)
public class VnpayClient {
    public static final ZoneId PROVIDER_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter WIRE = DateTimeFormatter.ofPattern("uuuuMMddHHmmss")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final List<String> QUERY_REQUEST = List.of("RequestId", "Version", "Command", "TmnCode", "TxnRef",
            "TransactionDate", "CreateDate", "IpAddr", "OrderInfo");
    private static final List<String> QUERY_RESPONSE = List.of("ResponseId", "Command", "ResponseCode", "Message",
            "TmnCode", "TxnRef", "Amount", "BankCode", "PayDate", "TransactionNo", "TransactionType",
            "TransactionStatus", "OrderInfo", "PromotionCode", "PromotionAmount");

    /** Everything the signed PAY URL depends on. Persist it so a replay returns the same URL. */
    public record PayInputs(String txnRef, long cashVnd, String createDate, String expireDate, String orderInfo,
            String ipAddress) {}

    public enum QueryOutcome { CAPTURED, FAILED, PENDING, NOT_FOUND, AMBIGUOUS, UNAVAILABLE }

    /** A verified, correlated result of {@code querydr}. Fields other than the outcome are set only when signed. */
    public record QueryResult(QueryOutcome outcome, String responseCode, String transactionStatus, String txnRef,
            Long amountVnd, Instant paidAt, String transactionNo) {
        static QueryResult of(QueryOutcome outcome) { return new QueryResult(outcome, null, null, null, null, null, null); }
    }

    private final VnpayProperties properties;
    private final HttpClient http;
    private final JsonMapper json = JsonMapper.builder().build();

    @org.springframework.beans.factory.annotation.Autowired
    public VnpayClient(VnpayProperties properties) {
        this(properties, HttpClient.newBuilder().connectTimeout(properties.requestTimeout()).build());
    }

    public VnpayClient(VnpayProperties properties, HttpClient http) {
        this.properties = properties;
        this.http = http;
    }

    public boolean enabled() { return properties.enabled(); }

    /** The immutable signed hosted-payment URL. {@code cashVnd} is scaled by 100 on the wire. */
    public String payUrl(PayInputs in) {
        Map<String, String> fields = new TreeMap<>();
        fields.put("vnp_Version", properties.version());
        fields.put("vnp_Command", "pay");
        fields.put("vnp_TmnCode", properties.tmnCode());
        fields.put("vnp_Amount", Long.toString(Math.multiplyExact(in.cashVnd(), 100L)));
        fields.put("vnp_CurrCode", "VND");
        fields.put("vnp_TxnRef", in.txnRef());
        fields.put("vnp_OrderInfo", in.orderInfo());
        fields.put("vnp_OrderType", "other");
        fields.put("vnp_Locale", "vn");
        fields.put("vnp_ReturnUrl", properties.returnUrl());
        fields.put("vnp_IpAddr", in.ipAddress());
        fields.put("vnp_CreateDate", in.createDate());
        fields.put("vnp_ExpireDate", in.expireDate());
        String data = canonical(fields);
        return properties.paymentUrl() + "?" + data + "&vnp_SecureHash=" + hmac(data);
    }

    /** True when the callback's {@code vnp_SecureHash} matches the other {@code vnp_} fields (constant time). */
    public boolean verifyCallback(Map<String, String> params) {
        String given = params.get("vnp_SecureHash");
        if (given == null || given.isBlank()) return false;
        Map<String, String> fields = new TreeMap<>();
        params.forEach((k, v) -> {
            if (k.startsWith("vnp_") && !k.equals("vnp_SecureHash") && !k.equals("vnp_SecureHashType") && v != null)
                fields.put(k, v);
        });
        return MessageDigest.isEqual(hmac(canonical(fields)).getBytes(StandardCharsets.US_ASCII),
                given.toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.US_ASCII));
    }

    /** Wire date in the provider zone: {@code yyyyMMddHHmmss}. */
    public static String format(Instant instant) { return WIRE.format(instant.atZone(PROVIDER_ZONE)); }

    /** Strict parse of a wire date to an instant, or empty for a missing or malformed value. */
    public static Optional<Instant> parse(String wire) {
        if (wire == null || !wire.matches("[0-9]{14}")) return Optional.empty();
        try {
            return Optional.of(java.time.LocalDateTime.parse(wire, WIRE).atZone(PROVIDER_ZONE).toInstant());
        } catch (java.time.DateTimeException invalid) {
            return Optional.empty();
        }
    }

    /**
     * Signed read-only {@code querydr} for the original reference and creation date. Never throws: transport errors,
     * the unsigned code 99 this sandbox terminal returns, and any unverifiable response are {@code UNAVAILABLE}.
     */
    public QueryResult query(String txnRef, String transactionDate, long expectedCashVnd) {
        try {
            Instant now = Instant.now();
            Map<String, String> request = new java.util.LinkedHashMap<>();
            request.put("vnp_RequestId", java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 32));
            request.put("vnp_Version", properties.version());
            request.put("vnp_Command", "querydr");
            request.put("vnp_TmnCode", properties.tmnCode());
            request.put("vnp_TxnRef", txnRef);
            request.put("vnp_TransactionDate", transactionDate);
            request.put("vnp_CreateDate", format(now));
            request.put("vnp_IpAddr", "127.0.0.1");
            request.put("vnp_OrderInfo", "Query " + txnRef);
            request.put("vnp_SecureHash", hmac(pipe(request, QUERY_REQUEST)));
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(properties.apiUrl()))
                    .timeout(properties.requestTimeout()).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(request))).build(),
                    HttpResponse.BodyHandlers.ofString());
            return interpret(response.statusCode(), response.body(), txnRef, expectedCashVnd);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return QueryResult.of(QueryOutcome.UNAVAILABLE);
        } catch (IOException | RuntimeException failure) {
            return QueryResult.of(QueryOutcome.UNAVAILABLE);
        }
    }

    QueryResult interpret(int status, String body, String txnRef, long expectedCashVnd) {
        if (status != 200) return QueryResult.of(QueryOutcome.UNAVAILABLE);
        JsonNode node = json.readTree(body);
        Map<String, String> fields = new java.util.HashMap<>();
        node.properties().forEach(e -> fields.put(e.getKey(), e.getValue().isString() ? e.getValue().asString()
                : e.getValue().isNull() ? "" : e.getValue().toString()));
        String given = fields.get("vnp_SecureHash");
        // The unsigned code 99 means the management API is unavailable for the terminal, not "no payment".
        if (given == null || !MessageDigest.isEqual(hmac(pipe(fields, QUERY_RESPONSE)).getBytes(StandardCharsets.US_ASCII),
                given.toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.US_ASCII)))
            return QueryResult.of(QueryOutcome.UNAVAILABLE);
        String code = fields.getOrDefault("vnp_ResponseCode", "");
        String txnStatus = fields.getOrDefault("vnp_TransactionStatus", "");
        if (!properties.tmnCode().equals(fields.get("vnp_TmnCode"))) return QueryResult.of(QueryOutcome.AMBIGUOUS);
        if ("91".equals(code)) return QueryResult.of(QueryOutcome.NOT_FOUND);
        if (!"00".equals(code)) return QueryResult.of(QueryOutcome.UNAVAILABLE);
        if (!txnRef.equals(fields.get("vnp_TxnRef"))) return QueryResult.of(QueryOutcome.AMBIGUOUS);
        Long amount = amountVnd(fields.get("vnp_Amount"));
        QueryOutcome outcome = switch (txnStatus) {
            case "00" -> amount != null && amount == expectedCashVnd ? QueryOutcome.CAPTURED : QueryOutcome.AMBIGUOUS;
            case "01" -> QueryOutcome.PENDING;
            case "02" -> QueryOutcome.FAILED;
            default -> QueryOutcome.AMBIGUOUS; // reversed, suspected fraud or refund states are never a clean capture
        };
        Instant paidAt = outcome == QueryOutcome.CAPTURED ? parse(fields.get("vnp_PayDate")).orElse(null) : null;
        return new QueryResult(outcome, code, txnStatus, txnRef, amount, paidAt, fields.get("vnp_TransactionNo"));
    }

    /** Wire amount (VND x 100) to VND, or null when it is not a whole number of VND. */
    public static Long amountVnd(String wire) {
        if (wire == null || !wire.matches("[0-9]{1,18}")) return null;
        long value = Long.parseLong(wire);
        return value % 100 == 0 ? value / 100 : null;
    }

    private static String canonical(Map<String, String> sorted) {
        return sorted.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.US_ASCII))
                .collect(Collectors.joining("&"));
    }

    private static String pipe(Map<String, String> fields, List<String> order) {
        return order.stream().map(name -> fields.getOrDefault("vnp_" + name, "")).collect(Collectors.joining("|"));
    }

    private String hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(properties.hashSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
