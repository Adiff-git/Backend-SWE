package com.example.demo.order.service.impl;

import com.example.demo.inventory.dto.request.ReservationLine;
import com.example.demo.inventory.dto.request.ResolutionCommand;
import com.example.demo.inventory.service.InventoryService;
import com.example.demo.order.converter.OrderConverter;
import com.example.demo.order.dto.request.CancelOrderRequest;
import com.example.demo.order.dto.response.AdminOrderResponse.Transition;
import com.example.demo.order.dto.response.CancellationRequestResponse;
import com.example.demo.order.entity.Order;
import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.exception.InvalidOrderRequestException;
import com.example.demo.order.exception.OrderConflictException;
import com.example.demo.order.exception.OrderNotFoundException;
import com.example.demo.order.repository.AdminOrderQueries;
import com.example.demo.order.repository.OrderCancellationRequestRepository;
import com.example.demo.order.repository.OrderItemRepository;
import com.example.demo.order.repository.OrderRepository;
import com.example.demo.order.service.OrderCancellationService;
import com.example.demo.order.service.OrderService;
import com.example.demo.points.service.PointWalletService;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cancellation of paid orders. Lock order: the order, then the request, then stock, then the buyer's user row (points).
 * The refund is a points credit only. Nothing here calls the payment provider.
 */
@Service @RequiredArgsConstructor
public class OrderCancellationServiceImpl implements OrderCancellationService {
    private final OrderRepository orders;
    private final OrderCancellationRequestRepository requests;
    private final OrderService customerOrders;
    private final OrderItemRepository items;
    private final OrderConverter converter;
    private final InventoryService inventory;
    private final PointWalletService wallet;
    private final AdminOrderQueries audit;
    private final Clock clock;
    @Value("${order.lock-timeout-ms:5000}") private long lockTimeoutMs = 5000;

    @Override @Transactional(isolation = Isolation.READ_COMMITTED)
    public Outcome cancelOrRequest(Long owner, Long orderId, CancelOrderRequest request) {
        if (owner == null || orderId == null || orderId < 1 || request == null || !request.isReasonValid()) throw new InvalidOrderRequestException();
        orders.setLockTimeout(lockTimeoutMs + "ms");
        Order order = orders.findOwnedForUpdate(owner, orderId).orElseThrow(OrderNotFoundException::new);
        boolean online = requests.paymentCode(orderId).filter("VNPAY"::equals).isPresent();
        if (!online) {
            customerOrders.cancelOrder(owner, orderId, request); // COD: immediate, points returned, idempotent
            return new Outcome(Outcome.Kind.CANCELLED, null);
        }
        if (request.getReason() == null) throw new InvalidOrderRequestException();
        var open = requests.findOpen(orderId);
        if (open.isPresent()) return new Outcome(Outcome.Kind.REQUESTED, open.get().withoutAdmin());
        if (order.getStatus() == OrderStatus.CANCELLED) {
            var latest = requests.findLatest(orderId);
            if (latest.isPresent() && latest.get().state().equals("REFUNDED")) return new Outcome(Outcome.Kind.REFUNDED, latest.get().withoutAdmin());
            throw new OrderConflictException();
        }
        // A rejected request closed the earlier one, so a new eligible request can follow it.
        if (order.getStatus() != OrderStatus.CONFIRMED) throw new OrderConflictException();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        long id = requests.insert(orderId, owner, request.getReason(), now);
        return new Outcome(Outcome.Kind.REQUESTED, requests.find(id).orElseThrow().withoutAdmin());
    }

    @Override @Transactional(readOnly = true)
    public Optional<CancellationRequestResponse> latestForBuyer(long orderId) {
        return requests.findLatest(orderId).map(CancellationRequestResponse::withoutAdmin);
    }

    @Override @Transactional(readOnly = true)
    public OrderCancellationRequestRepository.Page list(String state, int page, int size) { return requests.page(state, page, size); }

    @Override @Transactional(readOnly = true)
    public CancellationRequestResponse detail(long requestId) { return requests.find(requestId).orElseThrow(OrderNotFoundException::new); }

    @Override @Transactional(isolation = Isolation.READ_COMMITTED)
    public CancellationRequestResponse approve(long admin, long requestId) {
        Order order = lockOrderOf(requestId);
        var request = requests.lock(requestId).orElseThrow(OrderNotFoundException::new);
        if (request.state().equals("REFUNDED")) return request; // the same decision never credits twice
        if (!request.state().equals("REQUESTED") || order.getStatus() != OrderStatus.CONFIRMED) throw new OrderConflictException();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (now.isBefore(order.getPlacedAt())) throw new OrderConflictException();
        OrderStatus previous = order.getStatus();
        if (order.isInventoryManaged()) {
            var seed = converter.toInventorySeed(order, items.findDetails(order.getId()));
            inventory.releaseReservations(new ResolutionCommand(order.getId(), now, seed.getItems().stream()
                    .map(item -> new ReservationLine(item.getId(), item.getVariantId(), item.getQuantity())).toList()));
        }
        order.cancel(now, request.reason());
        var cash = orders.cashPayable(order.getId());
        Long points = orders.pointsUsed(order.getId());
        long credit = (points == null ? 0 : points) + (cash == null ? 0 : cash.longValueExact());
        // An order that paid nothing has nothing to refund. Leave the request open for an operator to handle.
        if (credit <= 0) throw new OrderConflictException();
        var entry = wallet.refundOrder(order.getCustomerId(), credit, order.getId(), admin);
        requests.refunded(requestId, admin, entry.getId(), credit, now);
        audit.recordTransition(order.getId(), new Transition(admin, previous, OrderStatus.CANCELLED, now));
        return requests.find(requestId).orElseThrow();
    }

    @Override @Transactional(isolation = Isolation.READ_COMMITTED)
    public CancellationRequestResponse reject(long admin, long requestId, String reason) {
        if (reason != null && reason.indexOf('\0') >= 0) throw new InvalidOrderRequestException();
        Order order = lockOrderOf(requestId);
        var request = requests.lock(requestId).orElseThrow(OrderNotFoundException::new);
        String normalized = reason == null || reason.isBlank() ? null : reason.strip();
        if (normalized != null && (normalized.indexOf('\0') >= 0 || normalized.codePointCount(0, normalized.length()) > 500)) {
            throw new InvalidOrderRequestException();
        }
        if (request.state().equals("REJECTED")) return request; // the same decision returns the recorded request
        if (!request.state().equals("REQUESTED") || order.getStatus() != OrderStatus.CONFIRMED) throw new OrderConflictException();
        requests.rejected(requestId, admin, normalized, clock.instant().truncatedTo(ChronoUnit.MICROS));
        return requests.find(requestId).orElseThrow();
    }

    @Override @Transactional(isolation = Isolation.READ_COMMITTED)
    public void cancelPaidOrderByAdmin(long admin, Order order, String reason) {
        String normalized = reason == null || reason.isBlank() ? null : reason.strip();
        if (normalized == null || normalized.indexOf('\0') >= 0 || normalized.codePointCount(0, normalized.length()) > 500) {
            throw new InvalidOrderRequestException();
        }
        if (order.getStatus() == OrderStatus.CANCELLED) return;
        if (order.getStatus() != OrderStatus.PENDING && order.getStatus() != OrderStatus.CONFIRMED) {
            throw new OrderConflictException();
        }
        var open = requests.lockOpen(order.getId());
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (now.isBefore(order.getPlacedAt())) throw new OrderConflictException();
        if (order.isInventoryManaged()) {
            var seed = converter.toInventorySeed(order, items.findDetails(order.getId()));
            inventory.releaseReservations(new ResolutionCommand(order.getId(), now, seed.getItems().stream()
                    .map(item -> new ReservationLine(item.getId(), item.getVariantId(), item.getQuantity())).toList()));
        }
        order.cancel(now, normalized);
        orders.flush();
        var cash = orders.cashPayable(order.getId());
        Long points = orders.pointsUsed(order.getId());
        long credit = (points == null ? 0L : points) + (cash == null ? 0L : cash.longValueExact());
        if (credit <= 0) throw new OrderConflictException();
        var entry = wallet.refundOrder(order.getCustomerId(), credit, order.getId(), admin);
        open.ifPresent(req -> requests.refunded(req.id(), admin, entry.getId(), credit, now));
    }

    @Override @Transactional(readOnly = true)
    public boolean hasOpen(long orderId) { return requests.hasOpen(orderId); }

    private Order lockOrderOf(long requestId) {
        long orderId = requests.orderIdOf(requestId).orElseThrow(OrderNotFoundException::new);
        orders.setLockTimeout(lockTimeoutMs + "ms");
        return orders.findForAdminUpdate(orderId).orElseThrow(OrderNotFoundException::new);
    }
}
