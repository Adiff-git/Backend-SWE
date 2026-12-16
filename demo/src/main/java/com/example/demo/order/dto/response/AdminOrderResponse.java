package com.example.demo.order.dto.response;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.order.entity.OrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

public final class AdminOrderResponse {
    private AdminOrderResponse() {}

    public record Customer(long id, String displayName) {}

    @Schema(name = "AdminOrderSummary")
    public record Summary(long id, String orderNumber, Instant placedAt, OrderStatus status,
            Customer customer, SellingPrice payableTotal) {}

    @Schema(name = "AdminOrderPage")
    public record Page(List<Summary> items, int page, int size, long totalElements, long totalPages) {}

    @Schema(name = "AdminOrderDetail")
    public record Detail(Customer customer, OrderDetailResponse order, List<Transition> transitions) {}

    public record Transition(long actorUserId, OrderStatus previousStatus, OrderStatus newStatus,
            Instant transitionedAt) {}
}
