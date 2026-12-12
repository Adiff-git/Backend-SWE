package com.example.demo.checkout.payment.service.impl;

import com.example.demo.checkout.payment.PaymentJob;
import com.example.demo.checkout.payment.VnpayClient;
import com.example.demo.checkout.payment.repository.PaymentSessionRepository;
import com.example.demo.checkout.payment.service.CheckoutPaymentService;
import com.example.demo.checkout.payment.service.CheckoutPaymentService.Resolution;
import com.example.demo.checkout.payment.service.PaymentJobService;
import com.example.demo.checkout.payment.service.PaymentReconciliationService;
import com.example.demo.checkout.payment.service.VnpayEvidenceService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Reconciles payment sessions without waiting for the buyer: an expiry check at the deadline, regular queries with doubling
 * backoff, a final check before the hold limit, then hourly and finally daily follow-ups for a released but unresolved payment.
 * Each step is a durable job, so a restart resumes where it stopped.
 */
@Service
public class PaymentReconciliationServiceImpl implements PaymentReconciliationService {
    private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationServiceImpl.class);
    static final Duration FIRST_BACKOFF = Duration.ofSeconds(30);
    static final Duration MAX_BACKOFF = Duration.ofMinutes(5);
    static final int MAX_REGULAR_QUERIES = 16;
    static final Duration FINAL_CHECK_LEAD = Duration.ofMinutes(1);
    static final Duration RELEASE_FOLLOW_UP = Duration.ofHours(1);
    static final int MAX_RELEASE_FOLLOW_UPS = 24;
    static final Duration MANUAL_FOLLOW_UP = Duration.ofDays(1);

    private final PaymentJobService jobs;
    private final PaymentSessionRepository sessions;
    private final CheckoutPaymentService payments;
    private final VnpayEvidenceService evidence;
    private final VnpayClient client;
    private final Clock clock;

    public PaymentReconciliationServiceImpl(PaymentJobService jobs, PaymentSessionRepository sessions,
            CheckoutPaymentService payments, VnpayEvidenceService evidence, VnpayClient client, Clock clock) {
        this.jobs = jobs;
        this.sessions = sessions;
        this.payments = payments;
        this.evidence = evidence;
        this.client = client;
        this.clock = clock;
    }

    @Override
    public int runDue(String workerId, int limit) {
        List<PaymentJob> claimed = jobs.claimDue(workerId, limit);
        for (PaymentJob job : claimed) {
            try {
                process(job, workerId);
            } catch (RuntimeException failure) {
                log.warn("Payment job {} failed; it will be retried", job.id(), failure);
                jobs.retryAt(job, workerId, clock.instant().plus(FIRST_BACKOFF), String.valueOf(failure.getMessage()));
            }
        }
        return claimed.size();
    }

    private void process(PaymentJob job, String owner) {
        var session = sessions.findById(job.sessionId()).orElse(null);
        if (session == null) { jobs.complete(job, owner); return; }
        Instant now = clock.instant();
        switch (job.type()) {
            case EXPIRY_CHECK -> {
                if (now.isBefore(session.expiresAt())) { jobs.retryAt(job, owner, session.expiresAt(), null); return; }
                // Hold-limit resolution is its own job, started one minute before the limit.
                jobs.schedule(session.id(), PaymentJob.Type.FINAL_CHECK, latest(session.holdUntil().minus(FINAL_CHECK_LEAD), now));
                regular(job, owner, session);
            }
            case RECONCILE -> regular(job, owner, session);
            case FINAL_CHECK -> finalCheck(job, owner, session);
            case RELEASE_FOLLOW_UP, MANUAL_REVIEW_FOLLOW_UP -> followUp(job, owner, session);
        }
    }

    /** One regular reconcile step: apply stored evidence, query the provider, apply again, then back off. */
    private void regular(PaymentJob job, String owner, PaymentSessionRepository.Row session) {
        Resolution first = payments.resolve(session.id(), false);
        if (settled(first, session.id())) { jobs.complete(job, owner); return; }
        query(session);
        Resolution second = payments.resolve(session.id(), false);
        if (settled(second, session.id())) { jobs.complete(job, owner); return; }
        if (job.attempts() >= MAX_REGULAR_QUERIES) { jobs.complete(job, owner); return; } // the final check takes over
        Duration wait = FIRST_BACKOFF.multipliedBy(1L << Math.min(job.attempts() - 1, 10));
        if (wait.compareTo(MAX_BACKOFF) > 0) wait = MAX_BACKOFF;
        jobs.retryAt(job, owner, clock.instant().plus(wait), null);
    }

    /** The last query before the hold limit. Applies the limit once it is reached, even after downtime. */
    private void finalCheck(PaymentJob job, String owner, PaymentSessionRepository.Row session) {
        query(session);
        boolean limit = !clock.instant().isBefore(session.holdUntil());
        Resolution result = payments.resolve(session.id(), limit);
        if (!limit && !settled(result, session.id())) {
            jobs.retryAt(job, owner, session.holdUntil(), null);
            return;
        }
        jobs.complete(job, owner);
        if (result == Resolution.PAYMENT_REVIEW) jobs.schedule(session.id(), PaymentJob.Type.RELEASE_FOLLOW_UP, clock.instant().plus(RELEASE_FOLLOW_UP));
    }

    /** After an uncertain release: keep asking hourly, then daily, until the original payment is resolved. */
    private void followUp(PaymentJob job, String owner, PaymentSessionRepository.Row session) {
        query(session);
        Resolution result = payments.resolve(session.id(), true);
        var current = sessions.findById(session.id()).orElseThrow();
        boolean resolved = result == Resolution.RECOVERY_CREDITED || current.state().equals("RECOVERY_CREDITED")
                || current.state().equals("FAILED") || current.state().equals("EXPIRED") || current.state().equals("ORDER_CREATED");
        if (resolved) { jobs.complete(job, owner); return; }
        if (job.type() == PaymentJob.Type.RELEASE_FOLLOW_UP && job.attempts() >= MAX_RELEASE_FOLLOW_UPS) {
            jobs.complete(job, owner);
            jobs.schedule(session.id(), PaymentJob.Type.MANUAL_REVIEW_FOLLOW_UP, clock.instant().plus(MANUAL_FOLLOW_UP));
            return;
        }
        Duration wait = job.type() == PaymentJob.Type.RELEASE_FOLLOW_UP ? RELEASE_FOLLOW_UP : MANUAL_FOLLOW_UP;
        jobs.retryAt(job, owner, clock.instant().plus(wait), null);
    }

    private void query(PaymentSessionRepository.Row session) {
        if (!client.enabled()) return;
        var result = client.query(session.txnRef(), session.payCreateDate(), session.cashPayableVnd());
        evidence.ingestQuery(session.id(), result);
    }

    private boolean settled(Resolution resolution, long sessionId) {
        return switch (resolution) {
            case ORDER_CREATED, RECOVERY_CREDITED, FAILED, EXPIRED -> true;
            case PAYMENT_REVIEW -> true;
            default -> false;
        };
    }

    private static Instant latest(Instant a, Instant b) { return a.isAfter(b) ? a : b; }
}
