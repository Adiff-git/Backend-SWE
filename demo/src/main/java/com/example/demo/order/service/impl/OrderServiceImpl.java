package com.example.demo.order.service.impl;

import com.example.demo.catalog.service.CatalogOrderReadService;
import com.example.demo.order.converter.OrderConverter;
import com.example.demo.order.dto.request.OrderListRequest;
import com.example.demo.order.dto.request.CancelOrderRequest;
import com.example.demo.order.entity.Order;
import com.example.demo.order.repository.OrderRepository;
import com.example.demo.order.validator.OrderValidator;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Instant;
import com.example.demo.order.dto.response.OrderPage;
import com.example.demo.order.dto.response.OrderDetailResponse;
import com.example.demo.order.dto.response.OrderReadSeed;
import com.example.demo.order.service.OrderReadService;
import com.example.demo.order.service.OrderService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import com.example.demo.order.dto.response.CancellationRequestResponse;
import com.example.demo.order.dto.response.OrderPaymentResponse;
import com.example.demo.order.dto.response.AdminOrderResponse.Transition;

@Service @RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {
    private final OrderReadService reads;
    private final CatalogOrderReadService images;
    private final OrderConverter converter;
    private final OrderRepository orders;
    private final OrderValidator validator;
    private final Clock clock;
    private final com.example.demo.order.repository.OrderItemRepository items;
    private final com.example.demo.inventory.service.InventoryService inventory;
    private final com.example.demo.points.service.PointWalletService wallet;
    private final com.example.demo.order.repository.OrderCancellationRequestRepository cancellations;
    private final com.example.demo.order.repository.OrderPaymentRepository payments;
    private final com.example.demo.order.repository.AdminOrderQueries adminOrderQueries;
    @Value("${order.lock-timeout-ms:5000}")
    private long lockTimeoutMs = 5000;

    @PostConstruct void validateConfiguration() {
        if (lockTimeoutMs <= 0) throw new IllegalArgumentException("Order lock timeout must be positive");
    }

    private final PlatformTransactionManager transactions;

    @Override public OrderPage listOrders(Long owner, OrderListRequest request) {
        OrderPageSnapshot snapshot = readSnapshot().execute(status -> {
            var seed = reads.getOrderPageSeed(owner, request);
            var paymentsByOrder = payments.statuses(seed.getHeaders().stream().map(OrderReadSeed.Header::getId).toList());
            return new OrderPageSnapshot(seed, paymentsByOrder);
        });
        var seed = snapshot.seed();
        return converter.toPage(seed, imageUrls(seed.getPreviews()), snapshot.paymentStatuses());
    }

    @Override public OrderDetailResponse getOrder(Long owner, Long id) {
        OrderDetailSnapshot snapshot = readSnapshot().execute(status -> {
            var seed = reads.getOrderSeed(owner, id);
            var payment = payments.find(id).map(OrderPaymentResponse::withoutAdmin).orElse(null);
            var transitions = adminOrderQueries.findTransitions(id);
            if (cancellations.paymentCode(id).filter("VNPAY"::equals).isEmpty()) {
                return new OrderDetailSnapshot(seed, payment, transitions, null, null);
            }
            var request = cancellations.findLatest(id).map(CancellationRequestResponse::withoutAdmin).orElse(null);
            Long credited = request != null && request.creditedVnd() != null ? request.creditedVnd()
                    : seed.getHeader().getStatus() == com.example.demo.order.entity.OrderStatus.CANCELLED
                        ? cancellations.refundedAmount(id).orElse(null) : null;
            return new OrderDetailSnapshot(seed, payment, transitions, request, credited);
        });
        var seed = snapshot.seed();
        var detail = converter.toDetail(seed, imageUrls(seed.getItems())).withPayment(snapshot.payment())
                .withCancellation(snapshot.cancellation(), snapshot.credited());
        return detail.withTimeline(OrderTimelineAssembler.assemble(detail, snapshot.transitions()));
    }

    private TransactionTemplate readSnapshot() {
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        tx.setReadOnly(true);
        return tx;
    }

    private record OrderPageSnapshot(OrderReadSeed.Page seed, Map<Long, String> paymentStatuses) {}
    private record OrderDetailSnapshot(OrderReadSeed.Detail seed, OrderPaymentResponse payment,
            List<Transition> transitions, CancellationRequestResponse cancellation, Long credited) {}

    @Override @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void cancelOrder(Long owner, Long id, CancelOrderRequest request) {
        cancelCodOrder(owner, id, request, null);
    }

    @Override @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void cancelOrderByAdmin(Long adminActorId, Long owner, Long id, CancelOrderRequest request) {
        if (adminActorId == null || adminActorId <= 0) throw new com.example.demo.common.identity.IdentityUnavailableException();
        cancelCodOrder(owner, id, request, adminActorId);
    }

    private void cancelCodOrder(Long owner, Long id, CancelOrderRequest request, Long adminActorId) {
        validator.validateRequest(owner,id,request);
        orders.setLockTimeout(lockTimeoutMs + "ms");
        Order order = orders.findOwnedForUpdate(owner,id).orElse(null);
        if (!validator.canCancel(order,owner)) return;
        // A paid order is cancelled through the paid-order cancellation flow, which refunds cash + points.
        if ("VNPAY".equals(orders.paymentCode(id))) throw new com.example.demo.order.exception.OrderConflictException();
        Instant at = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        validator.validateTime(order,at);
        if (order.isInventoryManaged()) {
            com.example.demo.order.dto.response.OrderInventorySeed seed = converter.toInventorySeed(order, items.findDetails(order.getId()));
            inventory.releaseReservations(new com.example.demo.inventory.dto.request.ResolutionCommand(order.getId(), at,
                    seed.getItems().stream().map(item -> new com.example.demo.inventory.dto.request.ReservationLine(item.getId(), item.getVariantId(), item.getQuantity())).toList()));
        }
        order.cancel(at,request.getReason());
        // The order lock is held, so the user row (the last lock) is taken after it. Points used come straight back.
        long points = java.util.Objects.requireNonNullElse(orders.pointsUsed(order.getId()), 0L);
        if (points > 0) wallet.refundOrder(order.getCustomerId(), points, order.getId(), adminActorId);
    }

    private Map<UUID,String> imageUrls(List<OrderReadSeed.Item> items) {
        List<UUID> ids = items.stream().map(OrderReadSeed.Item::getProductId).filter(Objects::nonNull).distinct().toList();
        return ids.isEmpty() ? Map.of() : images.getPrimaryImageUrls(ids);
    }
}
