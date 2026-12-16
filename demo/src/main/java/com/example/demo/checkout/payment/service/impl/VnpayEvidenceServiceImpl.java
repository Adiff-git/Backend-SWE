package com.example.demo.checkout.payment.service.impl;

import com.example.demo.checkout.payment.PaymentJob;
import com.example.demo.checkout.payment.PaymentSessionView;
import com.example.demo.checkout.payment.VnpayClient;
import com.example.demo.checkout.payment.repository.PaymentSessionRepository;
import com.example.demo.checkout.payment.service.CheckoutPaymentService;
import com.example.demo.checkout.payment.service.PaymentJobService;
import com.example.demo.checkout.payment.service.VnpayEvidenceService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Durable provider evidence. The IPN is signed, matched to one session, deduplicated and stored before it is acknowledged.
 * Return-URL parameters are read-only and never write state.
 */
@Service
@RequiredArgsConstructor
public class VnpayEvidenceServiceImpl implements VnpayEvidenceService {
    private static final Logger log = LoggerFactory.getLogger(VnpayEvidenceServiceImpl.class);
    private final VnpayClient client;
    private final PaymentSessionRepository sessions;
    private final CheckoutPaymentService payments;
    private final PaymentJobService jobs;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final com.example.demo.checkout.payment.VnpayProperties properties;
    private final JsonMapper json = JsonMapper.builder().build();

    private static final Ack OK = new Ack("00", "Confirm Success");
    private static final Ack DUPLICATE = new Ack("02", "Order already confirmed");
    private static final Ack NOT_FOUND = new Ack("01", "Order not found");
    private static final Ack BAD_AMOUNT = new Ack("04", "Invalid amount");
    private static final Ack BAD_SIGNATURE = new Ack("97", "Invalid signature");
    private static final Ack UNKNOWN = new Ack("99", "Unknown error");

    @Override
    public Ack ingestIpn(Map<String, String> params) {
        if (!client.enabled() || !client.verifyCallback(params)) return BAD_SIGNATURE;
        String ref = params.get("vnp_TxnRef");
        var session = ref == null ? null : sessions.findByTxnRef(ref).orElse(null);
        if (session == null || !properties.tmnCode().equals(params.get("vnp_TmnCode"))) return NOT_FOUND;
        Long amount = parseAmount(params.get("vnp_Amount"));
        if (amount == null || amount != session.cashPayableVnd() * 100) {
            record(session.id(), ref, params, "MISMATCH", null);
            return BAD_AMOUNT;
        }
        String code = params.getOrDefault("vnp_ResponseCode", "");
        String status = params.getOrDefault("vnp_TransactionStatus", "");
        boolean captured = "00".equals(code) && "00".equals(status);
        Instant payDate = captured ? VnpayClient.parse(params.get("vnp_PayDate")).orElse(null) : null;
        Optional<Long> stored = transactions.execute(tx -> record(session.id(), ref, params, captured ? "CAPTURED" : "NO_CAPTURE", payDate));
        if (stored == null) return UNKNOWN;
        try {
            payments.resolve(session.id(), false);
        } catch (RuntimeException failure) {
            // The evidence is durable; reconciliation retries the decision. Still acknowledge the observation.
            log.warn("Payment decision for session {} failed after evidence was stored; reconciliation will retry", session.id(), failure);
            jobs.schedule(session.id(), PaymentJob.Type.RECONCILE, clock.instant());
        }
        return stored.isPresent() ? OK : DUPLICATE;
    }

    private Optional<Long> record(long sessionId, String ref, Map<String, String> params, String outcome, Instant payDate) {
        String number = params.get("vnp_TransactionNo");
        String key = digest("IPN|" + ref + "|" + number + "|" + params.get("vnp_ResponseCode") + "|"
                + params.get("vnp_TransactionStatus") + "|" + params.get("vnp_Amount") + "|" + params.get("vnp_PayDate") + "|" + outcome);
        Map<String, String> redacted = new TreeMap<>();
        params.forEach((k, v) -> { if (k.startsWith("vnp_") && !k.equals("vnp_SecureHash")) redacted.put(k, v); });
        return sessions.insertEvidence(sessionId, ref, "IPN", key, params.get("vnp_ResponseCode"), params.get("vnp_TransactionStatus"),
                number, parseAmount(params.get("vnp_Amount")), outcome, payDate, null, null, json.writeValueAsString(redacted), clock.instant());
    }

    @Override
    public boolean ingestQuery(long sessionId, VnpayClient.QueryResult result) {
        String outcome = switch (result.outcome()) {
            case CAPTURED -> "CAPTURED";
            case FAILED -> "NO_CAPTURE";
            default -> null; // pending, missing, ambiguous or unavailable results prove nothing
        };
        if (outcome == null) return false;
        var session = sessions.findById(sessionId).orElseThrow();
        String key = digest("QUERYDR|" + session.txnRef() + "|" + result.transactionNo() + "|" + result.responseCode() + "|"
                + result.transactionStatus() + "|" + result.amountVnd() + "|" + result.paidAt() + "|" + outcome);
        return transactions.execute(tx -> sessions.insertEvidence(sessionId, session.txnRef(), "QUERYDR", key, result.responseCode(),
                result.transactionStatus(), result.transactionNo(), result.amountVnd() == null ? null : result.amountVnd() * 100, outcome,
                result.paidAt(), null, null, "{}", clock.instant()).isPresent());
    }

    @Override
    public Optional<PaymentSessionView> returnView(Map<String, String> params) {
        if (!client.enabled() || !client.verifyCallback(params)) return Optional.empty();
        String ref = params.get("vnp_TxnRef");
        return ref == null ? Optional.empty() : sessions.findByTxnRef(ref).flatMap(s -> payments.findOwned(s.userId(), s.id()));
    }

    private static Long parseAmount(String wire) {
        return wire != null && wire.matches("[0-9]{1,18}") ? Long.valueOf(wire) : null;
    }

    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
