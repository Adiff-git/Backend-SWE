package com.example.demo.points.service.impl;

import com.example.demo.points.entity.PointEntryType;
import com.example.demo.points.entity.PointLedgerEntry;
import com.example.demo.points.exception.InsufficientPointsException;
import com.example.demo.points.exception.PointsInvalidException;
import com.example.demo.points.exception.PointsKeyConflictException;
import com.example.demo.points.exception.PointsUserNotFoundException;
import com.example.demo.points.repository.PointLedgerRepository;
import com.example.demo.points.service.PointWalletService;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.REQUIRED)
public class PointWalletServiceImpl implements PointWalletService {
    private final PointLedgerRepository ledger;
    private final Clock clock;

    @Override @Transactional(readOnly = true)
    public long balance(long userId) {
        return ledger.balance(userId).orElseThrow(PointsUserNotFoundException::new);
    }

    @Override @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public LedgerPage ledger(long userId, int page, int size) {
        return new LedgerPage(ledger.page(userId, size, (long) page * size), page, size, ledger.count(userId));
    }

    @Override @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public WalletSnapshot view(long userId, int page, int size) {
        long currentBalance = ledger.balance(userId).orElseThrow(PointsUserNotFoundException::new);
        LedgerPage currentPage = new LedgerPage(ledger.page(userId, size, (long) page * size), page, size, ledger.count(userId));
        return new WalletSnapshot(currentBalance, currentPage);
    }

    @Override
    public PointLedgerEntry spendForOrder(long userId, long amount, long orderId) {
        return post(userId, PointEntryType.ORDER_SPEND, -positive(amount), orderId, null, null, null, null,
                () -> ledger.findByOrder("ORDER_SPEND", orderId));
    }

    @Override
    public PointLedgerEntry spendForSession(long userId, long amount, long paymentSessionId) {
        return post(userId, PointEntryType.ORDER_SPEND, -positive(amount), null, paymentSessionId, null, null, null,
                () -> ledger.findBySession("ORDER_SPEND", paymentSessionId));
    }

    @Override
    public PointLedgerEntry releaseHold(long userId, long amount, long paymentSessionId) {
        return post(userId, PointEntryType.HOLD_RELEASE, positive(amount), null, paymentSessionId, null, null, null,
                () -> ledger.findBySession("HOLD_RELEASE", paymentSessionId));
    }

    @Override
    public PointLedgerEntry creditPayment(long userId, long amount, long paymentSessionId) {
        return post(userId, PointEntryType.PAYMENT_CREDIT, positive(amount), null, paymentSessionId, null, null, null,
                () -> ledger.findBySession("PAYMENT_CREDIT", paymentSessionId));
    }

    @Override
    public PointLedgerEntry refundOrder(long userId, long amount, long orderId, Long adminId) {
        return post(userId, PointEntryType.ORDER_REFUND, positive(amount), orderId, null, adminId, null, null,
                () -> ledger.findByOrder("ORDER_REFUND", orderId));
    }

    @Override
    public PointLedgerEntry cashOut(long adminId, long userId, long amount, String note, String idempotencyKey) {
        positive(amount);
        // The user row lock serializes same-user retries, so a repeat sees the committed entry.
        return post(userId, PointEntryType.CASH_OUT, -amount, null, null, adminId, note, idempotencyKey, () -> {
            Optional<PointLedgerEntry> recorded = ledger.findByAdminKey(adminId, idempotencyKey);
            recorded.ifPresent(entry -> {
                if (entry.getUserId() != userId || entry.getAmount() != -amount
                        || !java.util.Objects.equals(entry.getNote(), note)) throw new PointsKeyConflictException();
            });
            return recorded;
        });
    }

    private PointLedgerEntry post(long userId, PointEntryType type, long signed, Long orderId, Long sessionId,
            Long adminId, String note, String key, Supplier<Optional<PointLedgerEntry>> recorded) {
        long balance = ledger.lockBalance(userId).orElseThrow(PointsUserNotFoundException::new);
        Optional<PointLedgerEntry> existing = recorded.get();
        if (existing.isPresent()) return existing.get();
        long next;
        try {
            next = Math.addExact(balance, signed);
        } catch (ArithmeticException overflow) {
            throw new PointsInvalidException();
        }
        if (next < 0) throw new InsufficientPointsException();
        ledger.setBalance(userId, next);
        try {
            return ledger.saveAndFlush(new PointLedgerEntry(userId, type, signed, next, orderId, sessionId, adminId,
                    note, key, Instant.now(clock)));
        } catch (org.springframework.dao.DataIntegrityViolationException raced) {
            // The same admin key committed for another user between the lookup and the insert.
            if (key != null) throw new PointsKeyConflictException();
            throw raced;
        }
    }

    private static long positive(long amount) {
        if (amount <= 0) throw new PointsInvalidException();
        return amount;
    }
}
