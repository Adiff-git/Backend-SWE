package com.example.demo.checkout.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.checkout.payment.VnpayClient.QueryOutcome;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** V23 (signing and wire data) and V27 (query failures) against a loopback provider stub. */
class VnpayClientTest {
    private static final String SECRET = "TESTSECRET0123456789";
    private static final List<String> RESPONSE_ORDER = List.of("ResponseId", "Command", "ResponseCode", "Message",
            "TmnCode", "TxnRef", "Amount", "BankCode", "PayDate", "TransactionNo", "TransactionType",
            "TransactionStatus", "OrderInfo", "PromotionCode", "PromotionAmount");
    private HttpServer server;
    private final AtomicReference<String> reply = new AtomicReference<>("{}");
    private final AtomicReference<Integer> replyStatus = new AtomicReference<>(200);
    private final AtomicReference<String> received = new AtomicReference<>();
    private volatile long delayMillis;

    @AfterEach
    void stop() { if (server != null) server.stop(0); }

    private VnpayClient client(Duration timeout) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try { Thread.sleep(delayMillis); } catch (InterruptedException ignored) { }
            byte[] body = reply.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(replyStatus.get(), body.length);
            try (var out = exchange.getResponseBody()) { out.write(body); }
        });
        server.start();
        return new VnpayClient(new VnpayProperties(false, "2.1.0", "TESTTMN1", SECRET,
                "https://pay.example.test/paymentv2/vpcpay.html", "http://127.0.0.1:" + server.getAddress().getPort() + "/api",
                "https://shop.example/return?a=1", "https://shop.example/ipn", timeout));
    }

    private VnpayClient pay() throws Exception { return client(Duration.ofSeconds(5)); }

    @Test
    void enabledConfigurationRequiresHttpsAndCredentials() {
        var ok = new VnpayProperties(true, "2.1.0", "T", "S", "https://a/b", "https://a/c", "https://r", "https://i", Duration.ofSeconds(30));
        assertThat(ok.enabled()).isTrue();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new VnpayProperties(true, "2.1.0", "", "S", "https://a/b",
                "https://a/c", "https://r", "https://i", Duration.ofSeconds(30))).isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new VnpayProperties(true, "2.1.0", "T", "S", "http://a/b",
                "https://a/c", "https://r", "https://i", Duration.ofSeconds(30))).isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new VnpayProperties(true, "2.1.0", "T", "S", "https://a/b",
                "https://a/c", "https://r", "", Duration.ofSeconds(30))).isInstanceOf(IllegalArgumentException.class);
        assertThat(new VnpayProperties(false, "x", "", "", "", "", "", "", Duration.ZERO).enabled()).isFalse();
    }

    @Test
    void payUrlMatchesTheIndependentlyComputedVector() throws Exception {
        String url = pay().payUrl(new VnpayClient.PayInputs("ORD123ABC", 10_000, "20261211140000", "20261211141500",
                "Thanh toan don hang ORD123ABC", "127.0.0.1"));
        assertThat(url).isEqualTo("https://pay.example.test/paymentv2/vpcpay.html?vnp_Amount=1000000&vnp_Command=pay"
                + "&vnp_CreateDate=20261211140000&vnp_CurrCode=VND&vnp_ExpireDate=20261211141500&vnp_IpAddr=127.0.0.1"
                + "&vnp_Locale=vn&vnp_OrderInfo=Thanh+toan+don+hang+ORD123ABC&vnp_OrderType=other"
                + "&vnp_ReturnUrl=https%3A%2F%2Fshop.example%2Freturn%3Fa%3D1&vnp_TmnCode=TESTTMN1&vnp_TxnRef=ORD123ABC"
                + "&vnp_Version=2.1.0&vnp_SecureHash=97379105b23130949570de905e7fa929039e22a287ae485c7f7b2ea79389561797807c378c10a4724fa55b94805d85fc9863160a5b628323a4d73cef5c922ee3");
    }

    @Test
    void callbackVerificationAcceptsOnlyUntamperedSignedParameters() throws Exception {
        var client = pay();
        String url = client.payUrl(new VnpayClient.PayInputs("ORD1", 5_000, "20261211140000", "20261211141500", "x y", "1.2.3.4"));
        Map<String, String> params = decode(URI.create(url).getRawQuery());
        assertThat(client.verifyCallback(params)).isTrue();
        params.put("vnp_SecureHashType", "HmacSHA512"); // not part of the signature
        assertThat(client.verifyCallback(params)).isTrue();
        var tampered = new HashMap<>(params);
        tampered.put("vnp_Amount", "1");
        assertThat(client.verifyCallback(tampered)).isFalse();
        var missing = new HashMap<>(params);
        missing.remove("vnp_SecureHash");
        assertThat(client.verifyCallback(missing)).isFalse();
        var upper = new HashMap<>(params);
        upper.put("vnp_SecureHash", params.get("vnp_SecureHash").toUpperCase());
        assertThat(client.verifyCallback(upper)).isTrue();
        var extra = new HashMap<>(params);
        extra.put("vnp_Extra", "1");
        assertThat(client.verifyCallback(extra)).isFalse();
    }

    @Test
    void wireTimesAreProviderZoneAndStrict() {
        Instant paid = VnpayClient.parse("20261211140714").orElseThrow();
        assertThat(paid).isEqualTo(Instant.parse("2026-12-11T07:07:14Z"));
        assertThat(VnpayClient.format(paid)).isEqualTo("20261211140714");
        assertThat(VnpayClient.parse("20261311140714")).isEmpty();
        assertThat(VnpayClient.parse("20261211250714")).isEmpty();
        assertThat(VnpayClient.parse("2026121114071")).isEmpty();
        assertThat(VnpayClient.parse("2026121114071x")).isEmpty();
        assertThat(VnpayClient.parse("")).isEmpty();
        assertThat(VnpayClient.parse(null)).isEmpty();
        assertThat(VnpayClient.amountVnd("1000000")).isEqualTo(10_000);
        assertThat(VnpayClient.amountVnd("1000050")).isNull();
        assertThat(VnpayClient.amountVnd("-100")).isNull();
        assertThat(VnpayClient.amountVnd(null)).isNull();
    }

    @Test
    void queryRequestIsSignedInTheDocumentedOrder() throws Exception {
        var client = pay();
        reply.set("{\"vnp_ResponseCode\":\"99\",\"vnp_Message\":\"Unexpected error\"}");
        client.query("ORD1", "20261211140000", 10_000);
        var sent = new LinkedHashMap<String, String>();
        new tools.jackson.databind.json.JsonMapper().readTree(received.get()).properties()
                .forEach(e -> sent.put(e.getKey(), e.getValue().asString()));
        assertThat(sent).containsEntry("vnp_Command", "querydr").containsEntry("vnp_TxnRef", "ORD1")
                .containsEntry("vnp_TransactionDate", "20261211140000").containsEntry("vnp_TmnCode", "TESTTMN1");
        String data = String.join("|", List.of("RequestId", "Version", "Command", "TmnCode", "TxnRef",
                "TransactionDate", "CreateDate", "IpAddr", "OrderInfo").stream().map(n -> sent.get("vnp_" + n)).toList());
        assertThat(sent.get("vnp_SecureHash")).isEqualTo(hmac(data));
        assertThat(sent.get("vnp_RequestId")).hasSizeLessThanOrEqualTo(32);
    }

    @Test
    void aSignedMatchingCaptureIsCapturedWithItsPaymentTime() throws Exception {
        var client = pay();
        reply.set(signed(response("00", "00", "ORD1", "1000000", "20261211140714")));
        var result = client.query("ORD1", "20261211140000", 10_000);
        assertThat(result.outcome()).isEqualTo(QueryOutcome.CAPTURED);
        assertThat(result.paidAt()).isEqualTo(Instant.parse("2026-12-11T07:07:14Z"));
        assertThat(result.amountVnd()).isEqualTo(10_000);
        assertThat(result.transactionNo()).isEqualTo("14000001");
    }

    @Test
    void aCaptureWithoutAUsablePayDateStillReportsCaptureWithUnknownTime() throws Exception {
        var client = pay();
        reply.set(signed(response("00", "00", "ORD1", "1000000", "garbage")));
        var result = client.query("ORD1", "20261211140000", 10_000);
        assertThat(result.outcome()).isEqualTo(QueryOutcome.CAPTURED);
        assertThat(result.paidAt()).isNull();
    }

    @Test
    void failedPendingAndNotFoundResultsAreDistinct() throws Exception {
        var client = pay();
        reply.set(signed(response("00", "02", "ORD1", "1000000", "")));
        assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).isEqualTo(QueryOutcome.FAILED);
        reply.set(signed(response("00", "01", "ORD1", "1000000", "")));
        assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).isEqualTo(QueryOutcome.PENDING);
        reply.set(signed(response("91", "01", "ORD1", "1000000", "")));
        assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).isEqualTo(QueryOutcome.NOT_FOUND);
    }

    @Test
    void mismatchesAndUnusualStatusesAreAmbiguousNeverCaptured() throws Exception {
        var client = pay();
        reply.set(signed(response("00", "00", "ORD1", "1000100", "20261211140714")));
        assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).isEqualTo(QueryOutcome.AMBIGUOUS);
        reply.set(signed(response("00", "00", "OTHER", "1000000", "20261211140714")));
        assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).isEqualTo(QueryOutcome.AMBIGUOUS);
        for (String status : List.of("04", "05", "06", "07", "09", "99")) {
            reply.set(signed(response("00", status, "ORD1", "1000000", "20261211140714")));
            assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).as(status).isEqualTo(QueryOutcome.AMBIGUOUS);
        }
        var wrongTerminal = response("00", "00", "ORD1", "1000000", "20261211140714");
        wrongTerminal.put("vnp_TmnCode", "OTHERTMN");
        reply.set(signed(wrongTerminal));
        assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).isEqualTo(QueryOutcome.AMBIGUOUS);
    }

    @Test
    void unsignedTamperedErrorAndTimedOutResponsesAreUnavailable() throws Exception {
        var client = client(Duration.ofMillis(300));
        reply.set("{\"vnp_ResponseCode\":\"99\",\"vnp_Message\":\"Unexpected error\"}");
        assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).isEqualTo(QueryOutcome.UNAVAILABLE);
        var tampered = response("00", "00", "ORD1", "1000000", "20261211140714");
        String body = signed(tampered).replace("1000000", "9999900");
        reply.set(body);
        assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).isEqualTo(QueryOutcome.UNAVAILABLE);
        reply.set("not json");
        assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).isEqualTo(QueryOutcome.UNAVAILABLE);
        reply.set(signed(response("00", "00", "ORD1", "1000000", "20261211140714")));
        replyStatus.set(500);
        assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).isEqualTo(QueryOutcome.UNAVAILABLE);
        replyStatus.set(200);
        delayMillis = 1_500;
        assertThat(client.query("ORD1", "20261211140000", 10_000).outcome()).isEqualTo(QueryOutcome.UNAVAILABLE);
    }

    private static Map<String, String> response(String code, String status, String ref, String amount, String payDate) {
        var r = new LinkedHashMap<String, String>();
        r.put("vnp_ResponseId", "resp1"); r.put("vnp_Command", "querydr"); r.put("vnp_ResponseCode", code);
        r.put("vnp_Message", "QueryDR Success"); r.put("vnp_TmnCode", "TESTTMN1"); r.put("vnp_TxnRef", ref);
        r.put("vnp_Amount", amount); r.put("vnp_BankCode", "NCB"); r.put("vnp_PayDate", payDate);
        r.put("vnp_TransactionNo", "14000001"); r.put("vnp_TransactionType", "01"); r.put("vnp_TransactionStatus", status);
        r.put("vnp_OrderInfo", "Query"); r.put("vnp_PromotionCode", ""); r.put("vnp_PromotionAmount", "");
        return r;
    }

    private static String signed(Map<String, String> fields) {
        var copy = new LinkedHashMap<>(fields);
        copy.put("vnp_SecureHash", hmac(String.join("|", RESPONSE_ORDER.stream().map(n -> fields.getOrDefault("vnp_" + n, "")).toList())));
        return new tools.jackson.databind.json.JsonMapper().writeValueAsString(copy);
    }

    private static String hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception impossible) { throw new IllegalStateException(impossible); }
    }

    private static Map<String, String> decode(String rawQuery) {
        var map = new HashMap<String, String>();
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            map.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return map;
    }
}
