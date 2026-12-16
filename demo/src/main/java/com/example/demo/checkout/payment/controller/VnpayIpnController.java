package com.example.demo.checkout.payment.controller;

import com.example.demo.checkout.payment.service.VnpayEvidenceService;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Server-to-server VNPAY callbacks. Authenticated by the signature only. */
@RestController
@RequiredArgsConstructor
public class VnpayIpnController {
    private final VnpayEvidenceService evidence;

    /** The documented acknowledgement: HTTP 200 with {@code RspCode} and {@code Message}, whatever the result. */
    @GetMapping("/api/payments/vnpay/ipn")
    public ResponseEntity<Map<String, String>> ipn(@RequestParam Map<String, String> params) {
        var ack = evidence.ingestIpn(params);
        Map<String, String> body = new LinkedHashMap<>();
        body.put("RspCode", ack.code());
        body.put("Message", ack.message());
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(body);
    }

    /** Browser return. It verifies and reports the session status, and never changes state. */
    @GetMapping("/api/payments/vnpay/return")
    public ResponseEntity<Map<String, Object>> browserReturn(@RequestParam Map<String, String> params) {
        var view = evidence.returnView(params);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("verified", view.isPresent());
        view.ifPresent(v -> { body.put("paymentId", v.paymentId()); body.put("status", v.status()); });
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(body);
    }
}
