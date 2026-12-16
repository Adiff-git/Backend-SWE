package com.example.demo.order.dto.response;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.order.entity.OrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record AdminSalesStatistics(
        Period period,
        Instant asOf,
        Summary summary,
        RefundSummary refundSummary,
        List<PaymentMethodBreakdown> paymentBreakdown,
        List<StatusBreakdown> statusBreakdown,
        PeriodComparison comparison,
        UnlinkedProducts unlinkedProducts,
        List<DailyTrend> dailyTrend,
        ProductPage topProducts) {

    public record Period(Instant from, Instant to, String timezone) {}

    @Schema(name = "AdminSalesStatisticsSummary")
    public record Summary(
            long ordersPlaced,
            long completedOrders,
            long cancelledOrders,
            BigInteger completedUnitsSold,
            SellingPrice grossMerchandiseValue,
            SellingPrice voucherDiscountTotal,
            SellingPrice shippingFeeTotal,
            SellingPrice netRevenue,
            SellingPrice completedOrderValue,
            SellingPrice netRevenueAfterRefunds,
            SellingPrice averageOrderValue,
            SellingPrice pointsRedeemedRevenue,
            SellingPrice cashRevenue) {}

    public record RefundSummary(
            long orderRefundCount,
            SellingPrice orderRefundAmount,
            long paymentCreditCount,
            SellingPrice paymentCreditAmount,
            long cashOutCount,
            SellingPrice cashOutAmount) {}

    public record PaymentMethodBreakdown(
            String methodCode,
            long completedOrders,
            SellingPrice netRevenue,
            SellingPrice completedOrderValue) {}

    public record StatusBreakdown(
            OrderStatus status,
            long orderCount,
            SellingPrice payableTotal,
            SellingPrice netMerchandiseTotal) {}

    public record PeriodComparison(
            Period previousPeriod,
            Summary previousSummary,
            Growth growthPct) {}

    public record Growth(
            BigDecimal netRevenuePct,
            BigDecimal completedOrdersPct,
            BigDecimal ordersPlacedPct,
            BigDecimal cancelledOrdersPct,
            BigDecimal completedUnitsSoldPct,
            BigDecimal averageOrderValuePct) {}

    @Schema(name = "AdminSalesStatisticsUnlinkedProducts")
    public record UnlinkedProducts(
            BigInteger unitsSold,
            SellingPrice merchandiseSalesValue,
            BigDecimal revenueContributionPct) {}

    public record DailyTrend(
            LocalDate date,
            long completedOrders,
            SellingPrice netRevenue,
            SellingPrice completedOrderValue,
            BigInteger unitsSold) {}

    @Schema(name = "AdminSalesTopProduct")
    public record Product(
            UUID productId,
            String productNameSnapshot,
            String primarySku,
            String status,
            BigInteger onHand,
            BigInteger unitsSold,
            SellingPrice merchandiseSalesValue,
            BigDecimal revenueContributionPct) {}

    @Schema(name = "AdminSalesTopProductPage")
    public record ProductPage(
            List<Product> items,
            int page,
            int size,
            long totalElements,
            long totalPages) {}
}
