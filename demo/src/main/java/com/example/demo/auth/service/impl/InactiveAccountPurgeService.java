package com.example.demo.auth.service.impl;

import com.example.demo.auth.repository.IdentityCleanupRepository;
import com.example.demo.storage.service.ObjectStorageService;
import com.example.demo.user.enums.AccountStatus;
import com.example.demo.user.service.UserService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Removes account data while preserving the user ID for historical records. */
@Service
public class InactiveAccountPurgeService {
    private static final Logger LOG = LoggerFactory.getLogger(InactiveAccountPurgeService.class);
    private static final int BATCH = 100;
    private final JdbcTemplate jdbc;
    private final UserService users;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final AccountRetentionPolicy retention;
    private final ObjectStorageService storage;
    private final IdentityCleanupRepository identityCleanup;

    public InactiveAccountPurgeService(JdbcTemplate jdbc, UserService users, PlatformTransactionManager transactions,
            Clock clock, AccountRetentionPolicy retention, ObjectStorageService storage, IdentityCleanupRepository identityCleanup) {
        this.jdbc = jdbc;
        this.users = users;
        this.tx = new TransactionTemplate(transactions);
        this.clock = clock;
        this.retention = retention;
        this.storage = storage;
        this.identityCleanup = identityCleanup;
    }

    public int purgeDue() {
        Instant cutoff = retention.cutoffAt(clock.instant());
        int purged = 0;
        long after = 0;
        while (true) {
            var due = jdbc.queryForList("""
                    SELECT id FROM users
                    WHERE id > ? AND account_status = 'INACTIVE' AND deactivated_at <= ?
                    ORDER BY id LIMIT ?
                    """, Long.class, after, Timestamp.from(cutoff), BATCH);
            for (long id : due) {
                try {
                    if (Boolean.TRUE.equals(tx.execute(status -> purge(id, cutoff)))) purged++;
                } catch (RuntimeException failure) {
                    LOG.warn("Inactive account {} could not be purged and will be retried ({})",
                            id, failure.getClass().getSimpleName());
                }
            }
            if (due.size() < BATCH) return purged;
            after = due.getLast();
        }
    }

    private boolean purge(long id, Instant cutoff) {
        var user = users.getUserEntityForUpdate(id);
        if (user.getAccountStatus() != AccountStatus.INACTIVE || user.getDeactivatedAt() == null
                || user.getDeactivatedAt().isAfter(cutoff) || hasUnsettledActivity(id)) return false;

        jdbc.update("DELETE FROM password_reset_tokens WHERE user_id=?", id);
        jdbc.update("DELETE FROM verification_mail_outbox WHERE challenge_id IN (SELECT id FROM email_verification_challenges WHERE user_id=?)", id);
        jdbc.update("DELETE FROM email_verification_challenges WHERE user_id=?", id);
        for (UUID session : jdbc.queryForList("SELECT id FROM authentication_sessions WHERE user_id=? ORDER BY id", UUID.class, id)) {
            for (UUID attempt : identityCleanup.sessionAttempts(session)) identityCleanup.deleteAttempt(attempt);
            identityCleanup.deleteSessionProofs(session);
        }
        jdbc.update("DELETE FROM google_identities WHERE user_id=?", id);
        jdbc.update("DELETE FROM addresses WHERE user_id=?", id);
        jdbc.update("DELETE FROM wishlist_items WHERE user_id=?", id);
        jdbc.update("DELETE FROM user_behavior_events WHERE customer_id=?", id);
        jdbc.update("""
                UPDATE users SET email=NULL, email_verified_at=NULL, username=NULL, display_name=NULL, phone_number=NULL,
                    gender=NULL, date_of_birth=NULL, profile_image_id=NULL, password=NULL, deactivated_at=NULL, purged_at=?
                WHERE id=?
                """, Timestamp.from(clock.instant()), id);
        queueUnattachedMedia(id);
        return true;
    }

    private boolean hasUnsettledActivity(long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT points > 0
                    OR EXISTS (SELECT FROM orders WHERE customer_id = users.id AND status IN ('PENDING','CONFIRMED','SHIPPING'))
                    OR EXISTS (SELECT FROM order_cancellation_requests WHERE user_id = users.id AND state = 'REQUESTED')
                    OR EXISTS (SELECT FROM checkout_payment_sessions WHERE user_id = users.id
                        AND (state IN ('AWAITING_PAYMENT','RECONCILING') OR review_state = 'OPEN'))
                FROM users WHERE id = ?
                """, Boolean.class, id));
    }

    private void queueUnattachedMedia(long id) {
        jdbc.update("""
                WITH removed AS (
                    DELETE FROM image_uploads i WHERE owner_user_id = ?
                        AND NOT EXISTS (SELECT FROM users u WHERE u.profile_image_id = i.id)
                        AND NOT EXISTS (SELECT FROM product_review_images r WHERE r.image_id = i.id)
                        AND NOT EXISTS (SELECT FROM product_images p WHERE p.source_image_id = i.id)
                        AND NOT EXISTS (SELECT FROM homepage_banners b WHERE b.image_id = i.id)
                    RETURNING staging_key, final_key, expires_at
                )
                INSERT INTO account_media_deletions(object_key, ready_at)
                    SELECT staging_key, expires_at FROM removed
                    UNION ALL
                    SELECT final_key, CURRENT_TIMESTAMP FROM removed WHERE final_key IS NOT NULL
                ON CONFLICT DO NOTHING
                """, id);
    }

    public void deleteQueuedMedia() {
        var now = Timestamp.from(clock.instant());
        var keys = jdbc.queryForList("""
                SELECT object_key FROM account_media_deletions WHERE ready_at <= ?
                ORDER BY ready_at, object_key LIMIT ?
                """, String.class, now, BATCH);
        for (String key : keys) {
            try {
                if (key.startsWith("staging/")) storage.deleteStaging(key);
                else storage.deleteUserImage(key);
                jdbc.update("DELETE FROM account_media_deletions WHERE object_key=?", key);
            } catch (RuntimeException failure) {
                jdbc.update("UPDATE account_media_deletions SET ready_at=? WHERE object_key=?",
                        Timestamp.from(clock.instant().plusSeconds(3600)), key);
                LOG.warn("Account media deletion will be retried ({})", failure.getClass().getSimpleName());
            }
        }
    }
}
