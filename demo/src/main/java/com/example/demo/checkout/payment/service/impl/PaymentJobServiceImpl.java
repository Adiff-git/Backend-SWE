package com.example.demo.checkout.payment.service.impl;

import com.example.demo.checkout.payment.PaymentJob;
import com.example.demo.checkout.payment.repository.PaymentJobRepository;
import com.example.demo.checkout.payment.service.PaymentJobService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentJobServiceImpl implements PaymentJobService {
    private final PaymentJobRepository jobs;
    private final Clock clock;
    private final Duration lease;

    public PaymentJobServiceImpl(PaymentJobRepository jobs, Clock clock,
            @Value("${checkout.payment-jobs.lease:PT2M}") Duration lease) {
        if (lease.isZero() || lease.isNegative()) throw new IllegalArgumentException("Payment job lease must be positive");
        this.jobs = jobs;
        this.clock = clock;
        this.lease = lease;
    }

    /** Joins the caller's transaction so the job commits with the state change that needs it. */
    @Override @Transactional
    public boolean schedule(long sessionId, PaymentJob.Type type, Instant runAt) {
        return jobs.schedule(sessionId, type, runAt, clock.instant());
    }

    @Override @Transactional
    public List<PaymentJob> claimDue(String owner, int limit) {
        Instant now = clock.instant();
        return jobs.claimDue(owner, now, now.plus(lease), limit);
    }

    @Override @Transactional
    public boolean complete(PaymentJob job, String owner) { return jobs.complete(job.id(), owner, clock.instant()); }

    @Override @Transactional
    public boolean retryAt(PaymentJob job, String owner, Instant runAt, String error) {
        return jobs.reschedule(job.id(), owner, runAt, error, clock.instant());
    }
}
