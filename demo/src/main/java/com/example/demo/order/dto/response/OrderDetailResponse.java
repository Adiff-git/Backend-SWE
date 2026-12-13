package com.example.demo.order.dto.response;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.order.entity.OrderStatus;
import java.time.Instant;
import java.util.List;
import lombok.Value;

@Value
@lombok.AllArgsConstructor
public class OrderDetailResponse {
    Long id;
    String orderNumber;
    Instant placedAt;
    OrderStatus status;
    String recipientNameSnapshot;
    String recipientPhoneSnapshot;
    String deliveryAddressSnapshot;
    List<OrderItemResponse> items;
    SellingPrice merchandiseTotal;
    SellingPrice payableTotal;
    Instant cancelledAt;
    Instant completedAt;
    String cancellationReason;
    SellingPrice voucherDiscount;
    com.example.demo.voucher.dto.response.VoucherSnapshot voucher;
    SellingPrice shippingFee;
    Long paymentMethodId;
    String note;
    long pointsUsedVnd;
    long cashPayableVnd;
    /** The latest cancellation request of a paid order, and the amount credited to points once it is refunded. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) CancellationRequestResponse cancellationRequest;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Long creditedVnd;
    /** The order's payment record: status, cash amount, points and when it was paid. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) OrderPaymentResponse payment;

    public OrderDetailResponse(Long id, String orderNumber, Instant placedAt, OrderStatus status, String recipientNameSnapshot,
            String recipientPhoneSnapshot, String deliveryAddressSnapshot, List<OrderItemResponse> items, SellingPrice merchandiseTotal,
            SellingPrice payableTotal, Instant cancelledAt, Instant completedAt, String cancellationReason, SellingPrice voucherDiscount,
            com.example.demo.voucher.dto.response.VoucherSnapshot voucher, SellingPrice shippingFee, Long paymentMethodId, String note,
            long pointsUsedVnd, long cashPayableVnd) {
        this(id, orderNumber, placedAt, status, recipientNameSnapshot, recipientPhoneSnapshot, deliveryAddressSnapshot, items,
                merchandiseTotal, payableTotal, cancelledAt, completedAt, cancellationReason, voucherDiscount, voucher, shippingFee,
                paymentMethodId, note, pointsUsedVnd, cashPayableVnd, null, null, null);
    }

    public OrderDetailResponse withCancellation(CancellationRequestResponse request, Long creditedVnd) {
        return new OrderDetailResponse(id, orderNumber, placedAt, status, recipientNameSnapshot, recipientPhoneSnapshot,
                deliveryAddressSnapshot, items, merchandiseTotal, payableTotal, cancelledAt, completedAt, cancellationReason,
                voucherDiscount, voucher, shippingFee, paymentMethodId, note, pointsUsedVnd, cashPayableVnd, request, creditedVnd, payment);
    }

    public OrderDetailResponse withPayment(OrderPaymentResponse record) {
        return new OrderDetailResponse(id, orderNumber, placedAt, status, recipientNameSnapshot, recipientPhoneSnapshot,
                deliveryAddressSnapshot, items, merchandiseTotal, payableTotal, cancelledAt, completedAt, cancellationReason,
                voucherDiscount, voucher, shippingFee, paymentMethodId, note, pointsUsedVnd, cashPayableVnd, cancellationRequest,
                creditedVnd, record);
    }
}
