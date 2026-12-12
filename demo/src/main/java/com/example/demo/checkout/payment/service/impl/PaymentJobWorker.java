package com.example.demo.checkout.payment.service.impl;

import com.example.demo.checkout.payment.VnpayClient;
import com.example.demo.checkout.payment.service.PaymentReconciliationService;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Polls for due payment jobs. A crashed worker's leases expire and another run takes the jobs over. */
@Component
@ConditionalOnProperty(name = "checkout.payment.worker.enabled", havingValue = "true", matchIfMissing = true)
public class PaymentJobWorker {
    private final PaymentReconciliationService reconciliation;
    private final VnpayClient client;
    private final String workerId = "worker-" + UUID.randomUUID();

    public PaymentJobWorker(PaymentReconciliationService reconciliation, VnpayClient client) {
        this.reconciliation = reconciliation;
        this.client = client;
    }

    @Scheduled(fixedDelayString = "${checkout.payment.worker.delay-ms:5000}", initialDelayString = "${checkout.payment.worker.delay-ms:5000}")
    public void poll() {
        if (!client.enabled()) return;
        reconciliation.runDue(workerId, 20);
    }
}
