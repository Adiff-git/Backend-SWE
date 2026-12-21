package com.example.demo.auth.repository;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import com.example.demo.auth.entity.PasswordResetToken;

/** The Reset link each user was last sent. Writes are single atomic statements. */
public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {
    /** Stores the user's token, replacing the last one. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "INSERT INTO password_reset_tokens(user_id,token_hash,expires_at,created_at) VALUES (:userId,:hash,:expiresAt,:now) "
            + "ON CONFLICT (user_id) DO UPDATE SET token_hash=EXCLUDED.token_hash, expires_at=EXCLUDED.expires_at, created_at=EXCLUDED.created_at", nativeQuery = true)
    int upsert(Long userId, String hash, Instant expiresAt, Instant now);

    @Query(value = "SELECT user_id FROM password_reset_tokens WHERE token_hash=:hash AND expires_at>:now", nativeQuery = true)
    Optional<Long> findUserId(String hash, Instant now);

    /** Uses the token up. Atomic, so two parallel submits of one link cannot both succeed. */
    @Query(value = "DELETE FROM password_reset_tokens WHERE token_hash=:hash AND expires_at>:now RETURNING user_id", nativeQuery = true)
    Optional<Long> consume(String hash, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM password_reset_tokens WHERE user_id=:userId", nativeQuery = true)
    int deleteForUser(Long userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            DELETE FROM password_reset_tokens WHERE id IN (
                SELECT id FROM password_reset_tokens WHERE expires_at <= :cutoff
                ORDER BY expires_at, id LIMIT :batchSize FOR UPDATE SKIP LOCKED
            )
            """, nativeQuery = true)
    int deleteExpired(Instant cutoff, int batchSize);
}
