package com.example.demo.points.dto;

import com.example.demo.points.entity.PointEntryType;
import com.example.demo.points.entity.PointLedgerEntry;
import java.time.Instant;
import java.util.List;

public final class PointsResponse {
    private PointsResponse() {}

    public record Balance(long balanceVnd) {}

    /** The buyer's own view. It never exposes the acting admin. */
    public record BuyerEntry(PointEntryType type, long amountVnd, long balanceAfterVnd, Long orderId, Long paymentId,
            String reason, Instant createdAt) {
        public static BuyerEntry of(PointLedgerEntry e) {
            return new BuyerEntry(e.getEntryType(), e.getAmount(), e.getBalanceAfter(), e.getOrderId(),
                    e.getPaymentSessionId(), e.getNote(), e.getCreatedAt());
        }
    }

    public record AdminEntry(long id, PointEntryType type, long amountVnd, long balanceAfterVnd, Long orderId,
            Long paymentId, Long adminId, String note, Instant createdAt) {
        public static AdminEntry of(PointLedgerEntry e) {
            return new AdminEntry(e.getId(), e.getEntryType(), e.getAmount(), e.getBalanceAfter(), e.getOrderId(),
                    e.getPaymentSessionId(), e.getAdminId(), e.getNote(), e.getCreatedAt());
        }
    }

    public record Page<T>(List<T> items, int page, int size, long totalElements, long totalPages) {}

    public record AdminView(long userId, long balanceVnd, Page<AdminEntry> ledger) {}
}
