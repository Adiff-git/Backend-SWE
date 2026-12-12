package com.example.demo.checkout.payment.service;

import com.example.demo.checkout.payment.PaymentJob;
import java.time.Instant;
import java.util.List;

public interface PaymentJobService {
    boolean schedule(long sessionId, PaymentJob.Type type, Instant runAt);

    List<PaymentJob> claimDue(String owner, int limit);

    boolean complete(PaymentJob job, String owner);

    boolean retryAt(PaymentJob job, String owner, Instant runAt, String error);
}
