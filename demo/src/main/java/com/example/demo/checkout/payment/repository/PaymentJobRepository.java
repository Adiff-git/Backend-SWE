package com.example.demo.checkout.payment.repository;

import com.example.demo.checkout.payment.PaymentJob;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Persistence for scheduled work. Every state change is a conditional write, so a stale worker cannot overwrite a newer outcome. */
@Repository
@RequiredArgsConstructor
public class PaymentJobRepository {
    private final JdbcClient jdbc;

    /** Schedules a job unless the session already has an open job of that type. Returns whether one was created. */
    public boolean schedule(long sessionId, PaymentJob.Type type, Instant runAt, Instant now) {
        return jdbc.sql("""
                INSERT INTO checkout_payment_jobs(session_id,job_type,run_at,created_at,updated_at)
                VALUES (:session,:type,:runAt,:now,:now) ON CONFLICT (session_id, job_type) WHERE state <> 'DONE' DO NOTHING""")
                .param("session", sessionId).param("type", type.name())
                .param("runAt", Timestamp.from(runAt)).param("now", Timestamp.from(now)).update() == 1;
    }

    /** Leases up to {@code limit} due jobs, including claimed jobs whose lease has expired. Concurrent workers skip each other's rows. */
    public List<PaymentJob> claimDue(String owner, Instant now, Instant leaseUntil, int limit) {
        return jdbc.sql("""
                UPDATE checkout_payment_jobs SET state='CLAIMED', lease_owner=:owner, lease_until=:lease,
                    attempts=attempts+1, updated_at=:now
                WHERE id IN (SELECT id FROM checkout_payment_jobs
                    WHERE (state='SCHEDULED' AND run_at <= :now) OR (state='CLAIMED' AND lease_until <= :now)
                    ORDER BY run_at, id FOR UPDATE SKIP LOCKED LIMIT :limit)
                RETURNING id, session_id, job_type, attempts, run_at""")
                .param("owner", owner).param("lease", Timestamp.from(leaseUntil)).param("now", Timestamp.from(now))
                .param("limit", limit)
                .query((rs, row) -> new PaymentJob(rs.getLong("id"), rs.getLong("session_id"),
                        PaymentJob.Type.valueOf(rs.getString("job_type")), rs.getInt("attempts"),
                        rs.getTimestamp("run_at").toInstant())).list();
    }

    /** Finishes a job only while the caller still holds its lease. */
    public boolean complete(long id, String owner, Instant now) {
        return jdbc.sql("""
                UPDATE checkout_payment_jobs SET state='DONE', lease_owner=NULL, lease_until=NULL, updated_at=:now
                WHERE id=:id AND state='CLAIMED' AND lease_owner=:owner""")
                .param("id", id).param("owner", owner).param("now", Timestamp.from(now)).update() == 1;
    }

    /** Returns a leased job to the schedule for a later attempt, only while the caller still holds its lease. */
    public boolean reschedule(long id, String owner, Instant runAt, String error, Instant now) {
        return jdbc.sql("""
                UPDATE checkout_payment_jobs SET state='SCHEDULED', run_at=:runAt, lease_owner=NULL, lease_until=NULL,
                    last_error=:error, updated_at=:now
                WHERE id=:id AND state='CLAIMED' AND lease_owner=:owner""")
                .param("id", id).param("owner", owner).param("runAt", Timestamp.from(runAt))
                .param("error", error == null ? null : error.substring(0, Math.min(error.length(), 500)))
                .param("now", Timestamp.from(now)).update() == 1;
    }
}
