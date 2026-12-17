package com.example.demo.order.service;

import com.example.demo.order.dto.request.CancelOrderRequest;
import com.example.demo.order.dto.response.CancellationRequestResponse;
import com.example.demo.order.repository.OrderCancellationRequestRepository;
import java.util.Optional;

public interface OrderCancellationService {
    /** What a buyer's cancel call did: a COD order cancelled at once, or the VNPAY request now open or already refunded. */
    record Outcome(Kind kind, CancellationRequestResponse request) {
        public enum Kind { CANCELLED, REQUESTED, REFUNDED }
    }

    /**
     * The buyer cancels. COD cancels immediately and returns used points. A confirmed VNPAY order opens (or replays) the one
     * open request and stays confirmed. A refunded request replays as such, and any other state is a conflict.
     */
    Outcome cancelOrRequest(Long owner, Long orderId, CancelOrderRequest request);

    /** The request that explains an order's cancellation state to its buyer, without admin identity. */
    Optional<CancellationRequestResponse> latestForBuyer(long orderId);

    OrderCancellationRequestRepository.Page list(String state, int page, int size);

    CancellationRequestResponse detail(long requestId);

    /** Approves in one transaction: request refunded, order cancelled, stock released once and points credited once. */
    CancellationRequestResponse approve(long admin, long requestId);

    CancellationRequestResponse reject(long admin, long requestId, String reason);

    /**
     * Direct admin cancellation of a paid (VNPAY) order while holding the order lock: cancels the order, releases
     * stock once, refunds total paid to the buyer's points wallet with the admin ID, and resolves any open request.
     */
    void cancelPaidOrderByAdmin(long admin, com.example.demo.order.entity.Order lockedOrder, String reason);

    /** True when an open request pauses fulfillment of the order. */
    boolean hasOpen(long orderId);
}
