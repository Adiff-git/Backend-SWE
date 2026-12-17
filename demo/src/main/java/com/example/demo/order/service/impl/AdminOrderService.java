package com.example.demo.order.service.impl;

import com.example.demo.order.converter.OrderConverter;
import com.example.demo.order.dto.request.AdminOrderFilter;
import com.example.demo.order.dto.request.AdminOrderStatusRequest;
import com.example.demo.order.dto.response.AdminOrderResponse.Detail;
import com.example.demo.order.dto.response.AdminOrderResponse.Page;
import com.example.demo.order.dto.response.AdminOrderResponse.Transition;
import com.example.demo.order.entity.Order;
import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.exception.OrderConflictException;
import com.example.demo.order.exception.OrderNotFoundException;
import com.example.demo.order.repository.AdminOrderQueries;
import com.example.demo.order.repository.OrderRepository;
import com.example.demo.order.service.OrderCancellationService;
import com.example.demo.order.service.OrderCompletionService;
import com.example.demo.order.service.OrderReadService;
import com.example.demo.order.service.OrderService;
import com.example.demo.order.validator.OrderValidator;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminOrderService {
    private final OrderRepository orders;
    private final AdminOrderQueries queries;
    private final OrderReadService reads;
    private final OrderConverter converter;
    private final OrderService customerOrders;
    private final OrderCancellationService paidCancellations;
    private final OrderCompletionService completion;
    private final com.example.demo.order.repository.OrderPaymentRepository payments;
    private final OrderValidator validator;
    private final Clock clock;
    @Value("${order.lock-timeout-ms:5000}")
    private long lockTimeoutMs;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(AdminOrderFilter filter) {
        return queries.findPage(filter);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(long id) {
        Order order = orders.findById(id).orElseThrow(OrderNotFoundException::new);
        long owner = order.getCustomerId();
        return new Detail(queries.findCustomer(owner),
                converter.toDetail(reads.getOrderSeed(owner, id), Map.of()).withPayment(payments.find(id).orElse(null)), queries.findTransitions(id));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void process(long actor, long id, AdminOrderStatusRequest command) {
        orders.setLockTimeout(lockTimeoutMs + "ms");
        Order order = orders.findForAdminUpdate(id).orElseThrow(OrderNotFoundException::new);
        OrderStatus previous = order.getStatus();
        Instant transitionTime = null;
        switch (command.status()) {
            case CONFIRMED -> {
                if (previous == OrderStatus.CONFIRMED) return;
                if (previous != OrderStatus.PENDING) throw new OrderConflictException();
                transitionTime = clock.instant().truncatedTo(ChronoUnit.MICROS);
                validator.validateTime(order, transitionTime);
                order.confirm();
                orders.flush();
            }
            case SHIPPING -> {
                if (previous == OrderStatus.SHIPPING) return;
                if (previous != OrderStatus.CONFIRMED || orders.hasOpenCancellationRequest(id)) {
                    throw new OrderConflictException();
                }
                transitionTime = clock.instant().truncatedTo(ChronoUnit.MICROS);
                validator.validateTime(order, transitionTime);
                order.ship();
                orders.flush();
            }
            case CANCELLED -> {
                if ("VNPAY".equals(orders.paymentCode(id))) {
                    paidCancellations.cancelPaidOrderByAdmin(actor, order, command.cancellation().getReason());
                } else {
                    customerOrders.cancelOrderByAdmin(actor, order.getCustomerId(), id, command.cancellation());
                }
                transitionTime = order.getCancelledAt();
            }
            case COMPLETED -> {
                completion.completeOrder(order.getCustomerId(), id);
                // Completing a COD order is the cash collection. The database marks the payment PAID; this records who confirmed it.
                if (previous != order.getStatus()) {
                    orders.flush(); // the payment trigger fires on the order update, which must reach the database first
                    payments.confirmCod(id, actor);
                }
                transitionTime = order.getCompletedAt();
            }
            default -> throw new com.example.demo.order.exception.InvalidOrderRequestException();
        }

        if (previous != order.getStatus()) {
            queries.recordTransition(id, new Transition(actor, previous, order.getStatus(), transitionTime));
        }
    }
}
