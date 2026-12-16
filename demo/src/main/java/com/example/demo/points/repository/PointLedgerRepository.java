package com.example.demo.points.repository;

import com.example.demo.points.entity.PointLedgerEntry;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface PointLedgerRepository extends Repository<PointLedgerEntry, Long> {
    PointLedgerEntry saveAndFlush(PointLedgerEntry entry);

    /** Locks the user row. This is the last lock in the checkout lock order. */
    @Query(value = "SELECT points FROM users WHERE id=:userId FOR UPDATE", nativeQuery = true)
    Optional<Long> lockBalance(long userId);

    @Query(value = "SELECT points FROM users WHERE id=:userId", nativeQuery = true)
    Optional<Long> balance(long userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE users SET points=:balance WHERE id=:userId", nativeQuery = true)
    int setBalance(long userId, long balance);

    @Query(value = "SELECT * FROM point_ledger WHERE entry_type=:type AND order_id=:orderId", nativeQuery = true)
    Optional<PointLedgerEntry> findByOrder(String type, long orderId);

    @Query(value = "SELECT * FROM point_ledger WHERE entry_type=:type AND payment_session_id=:sessionId", nativeQuery = true)
    Optional<PointLedgerEntry> findBySession(String type, long sessionId);

    @Query(value = "SELECT * FROM point_ledger WHERE admin_id=:adminId AND idempotency_key=:key", nativeQuery = true)
    Optional<PointLedgerEntry> findByAdminKey(long adminId, String key);

    @Query(value = "SELECT * FROM point_ledger WHERE user_id=:userId ORDER BY id DESC LIMIT :size OFFSET :offset", nativeQuery = true)
    List<PointLedgerEntry> page(long userId, int size, long offset);

    @Query(value = "SELECT count(*) FROM point_ledger WHERE user_id=:userId", nativeQuery = true)
    long count(long userId);
}
