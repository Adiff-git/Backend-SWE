package com.example.demo.order.dto.response;

import com.example.demo.catalog.dto.response.SellingPrice;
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
    public record UnlinkedProducts(BigInteger unitsSold, SellingPrice merchandiseSalesValue) {}
    public record ProductPage(List<Product> items, int page, int size, long totalElements, long totalPages) {}
    public record Product(UUID productId, String productNameSnapshot, String status, BigInteger onHand,
            BigInteger unitsSold, SellingPrice merchandiseSalesValue) {}
}
