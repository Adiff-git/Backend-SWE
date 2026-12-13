package com.example.demo.auth.service.impl;

import com.example.demo.user.enums.AccountStatus;
import com.example.demo.user.service.UserService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes accounts that stayed INACTIVE for the retention period. The user's personal data and sign-in methods are
 * deleted, and the row is kept as an anonymous tombstone ({@code deleted-<id>}, no email, no password), because orders,
 * reviews and the points ledger must keep pointing at a user. The email and username are free to register again.
 * Each account is its own transaction, so one failure does not stop the batch.
 */
@Service
public class InactiveAccountPurgeService {
    private static final Logger LOG = LoggerFactory.getLogger(InactiveAccountPurgeService.class);
    private static final int BATCH = 100;
    private final JdbcTemplate jdbc;
    private final UserService users;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Duration retention;

    public InactiveAccountPurgeService(JdbcTemplate jdbc, UserService users, PlatformTransactionManager transactions,
            Clock clock, @Value("${security.account.inactive-retention-days:30}") long retentionDays) {
        this.jdbc = jdbc;
        this.users = users;
        this.tx = new TransactionTemplate(transactions);
        this.clock = clock;
        this.retention = Duration.ofDays(retentionDays);
    }

    /** Purges every account that is due. Returns how many were purged. */
    public int purgeDue() {
        Instant cutoff = clock.instant().minus(retention);
        int purged = 0;
        List<Long> due;
        java.util.Set<Long> failed = new java.util.HashSet<>();
        do {
            due = jdbc.queryForList("SELECT id FROM users WHERE account_status='INACTIVE' AND deactivated_at<=? ORDER BY id LIMIT ?",
                    Long.class, java.sql.Timestamp.from(cutoff), BATCH + failed.size()).stream().filter(id -> !failed.contains(id)).toList();
            for (Long id : due) {
                try {
                    if (Boolean.TRUE.equals(tx.execute(status -> purge(id, cutoff)))) purged++;
                } catch (RuntimeException failure) {
                    failed.add(id);
                    LOG.warn("Inactive account {} could not be purged and will be retried", id);
                }
            }
        } while (!due.isEmpty() && due.size() >= BATCH);
        return purged;
    }

    private boolean purge(Long id, Instant cutoff) {
        var user = users.getUserEntityForUpdate(id);
        // Re-checked under the lock: the owner may have signed in again after the list was read.
        if (user.getAccountStatus() != AccountStatus.INACTIVE || user.getDeactivatedAt() == null || user.getDeactivatedAt().isAfter(cutoff)) return false;
        jdbc.update("DELETE FROM password_reset_tokens WHERE user_id=?", id);
        jdbc.update("DELETE FROM verification_mail_outbox WHERE challenge_id IN (SELECT id FROM email_verification_challenges WHERE user_id=?)", id);
        jdbc.update("DELETE FROM email_verification_challenges WHERE user_id=?", id);
        jdbc.update("DELETE FROM google_identities WHERE user_id=?", id);
        jdbc.update("DELETE FROM addresses WHERE user_id=?", id);
        jdbc.update("DELETE FROM wishlist_items WHERE user_id=?", id);
        jdbc.update("UPDATE users SET email=NULL, email_verified_at=NULL, username='deleted-'||id, display_name=NULL, phone_number=NULL, "
                + "gender=NULL, date_of_birth=NULL, profile_image_id=NULL, password=NULL, deactivated_at=NULL WHERE id=?", id);
        return true;
    }
}
