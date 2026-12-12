package com.example.demo.points.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** One append-only wallet movement. The database rejects updates and deletes. */
@Entity @Table(name = "point_ledger") @Getter @NoArgsConstructor
public class PointLedgerEntry {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, updatable = false) private Long userId;
    @Enumerated(EnumType.STRING) @Column(nullable = false, updatable = false, columnDefinition = "TEXT") private PointEntryType entryType;
    @Column(nullable = false, updatable = false) private long amount;
    @Column(nullable = false, updatable = false) private long balanceAfter;
    @Column(updatable = false) private Long orderId;
    @Column(updatable = false) private Long paymentSessionId;
    @Column(updatable = false) private Long adminId;
    @Column(updatable = false, columnDefinition = "TEXT") private String note;
    @Column(updatable = false, columnDefinition = "TEXT") private String idempotencyKey;
    @Column(nullable = false, updatable = false) private Instant createdAt;

    public PointLedgerEntry(long userId, PointEntryType entryType, long amount, long balanceAfter, Long orderId,
            Long paymentSessionId, Long adminId, String note, String idempotencyKey, Instant createdAt) {
        this.userId = userId;
        this.entryType = entryType;
        this.amount = amount;
        this.balanceAfter = balanceAfter;
        this.orderId = orderId;
        this.paymentSessionId = paymentSessionId;
        this.adminId = adminId;
        this.note = note;
        this.idempotencyKey = idempotencyKey;
        this.createdAt = createdAt;
    }
}
