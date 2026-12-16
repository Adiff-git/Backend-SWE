package com.example.demo.order.dto.response;

import com.example.demo.catalog.dto.response.SellingPrice;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record AdminSalesOverview(Period period, Instant asOf, long ordersPlaced, long completedOrders,
        long cancelledOrders, SellingPrice completedOrderValue, BigInteger completedUnitsSold,
        UnlinkedProducts unlinkedProducts, List<Day> dailyTrend, ProductPage topProducts) {

    public record Period(Instant from, Instant to, String timezone) {}
    public record Day(LocalDate date, long completedOrders, SellingPrice completedOrderValue, BigInteger unitsSold) {}
    @Schema(name = "AdminSalesUnlinkedProducts")
    public record UnlinkedProducts(BigInteger unitsSold, SellingPrice merchandiseSalesValue) {}
    @Schema(name = "AdminSalesProductPage")
    public record ProductPage(List<Product> items, int page, int size, long totalElements, long totalPages) {}
    @Schema(name = "AdminSalesProduct")
    public record Product(UUID productId, String productNameSnapshot, String status, BigInteger onHand,
            BigInteger unitsSold, SellingPrice merchandiseSalesValue) {}
}
