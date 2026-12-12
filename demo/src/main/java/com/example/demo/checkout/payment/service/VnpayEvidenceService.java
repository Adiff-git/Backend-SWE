package com.example.demo.checkout.payment.service;

import java.util.Map;

public interface VnpayEvidenceService {
    /** The documented IPN acknowledgement. The HTTP status is always 200. */
    record Ack(String code, String message) {}

    /** Verifies and records a server-to-server IPN, then applies the payment decision. Never trusts a return URL. */
    Ack ingestIpn(Map<String, String> params);

    /** Records a signed {@code querydr} result for the session. Returns true when it was new evidence. */
    boolean ingestQuery(long sessionId, com.example.demo.checkout.payment.VnpayClient.QueryResult result);

    /** A verified read-only view for the browser return: the session's public status, or empty if unverifiable. */
    java.util.Optional<com.example.demo.checkout.payment.PaymentSessionView> returnView(Map<String, String> params);
}
