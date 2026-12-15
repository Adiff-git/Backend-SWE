package com.example.demo.order.service.impl;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.order.dto.request.AdminSalesStatisticsRequest;
import com.example.demo.order.dto.response.AdminSalesStatistics;
import com.example.demo.order.dto.response.AdminSalesStatistics.DailyTrend;
import com.example.demo.order.dto.response.AdminSalesStatistics.Growth;
import com.example.demo.order.dto.response.AdminSalesStatistics.Period;
import com.example.demo.order.dto.response.AdminSalesStatistics.PeriodComparison;
import com.example.demo.order.dto.response.AdminSalesStatistics.Product;
import com.example.demo.order.dto.response.AdminSalesStatistics.ProductPage;
import com.example.demo.order.dto.response.AdminSalesStatistics.StatusBreakdown;
import com.example.demo.order.dto.response.AdminSalesStatistics.Summary;
import com.example.demo.order.dto.response.AdminSalesStatistics.UnlinkedProducts;
import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.repository.AdminSalesStatisticsQueries;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminSalesStatisticsService {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private final AdminSalesStatisticsQueries queries;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminSalesStatistics statistics(AdminSalesStatisticsRequest request, Instant asOf) {
        var raw = queries.summary(request.from(), request.to());
        Summary currentSummary = toSummary(raw);

        var paymentBreakdown = queries.paymentBreakdown(request.from(), request.to());
        var refundSummary = queries.refundSummary(request.from(), request.to());
        var statusBreakdown = zeroFillStatuses(queries.statusBreakdown(request.from(), request.to()));

        PeriodComparison comparison = null;
        if (request.compare()) {
            Duration span = Duration.between(request.from(), request.to());
            Instant prevFrom = request.from().minus(span);
            Instant prevTo = request.from();
            Summary prevSummary = toSummary(queries.summary(prevFrom, prevTo));
            comparison = new PeriodComparison(
                    new Period(prevFrom, prevTo, request.timezone().getId()),
                    prevSummary,
                    computeGrowth(currentSummary, prevSummary));
        }

        List<DailyTrend> dailyTrend = zeroFillDailyTrend(request, queries.dailyTrend(request.from(), request.to(), request.timezone()));

        BigInteger denominator = raw.grossMerchandiseValue();
        UnlinkedProducts unlinked = new UnlinkedProducts(
                raw.unlinkedUnits(),
                vnd(raw.unlinkedValue()),
                sharePct(raw.unlinkedValue(), denominator));

        var rawProducts = queries.products(request);
        List<Product> products = rawProducts.items().stream()
                .map(p -> new Product(
                        p.productId(),
                        p.productNameSnapshot(),
                        p.primarySku(),
                        p.status(),
                        p.onHand(),
                        p.unitsSold(),
                        vnd(p.merchandiseSalesValue()),
                        sharePct(p.merchandiseSalesValue(), denominator)))
                .toList();
        long total = rawProducts.totalElements();
        long pages = total / request.size() + (total % request.size() == 0 ? 0 : 1);

        return new AdminSalesStatistics(
                new Period(request.from(), request.to(), request.timezone().getId()),
                asOf,
                currentSummary,
                refundSummary,
                paymentBreakdown,
                statusBreakdown,
                comparison,
                unlinked,
                dailyTrend,
                new ProductPage(products, request.page(), request.size(), total, pages));
    }

    static Summary toSummary(AdminSalesStatisticsQueries.RawSummary raw) {
        SellingPrice aov = raw.completedOrders() == 0
                ? null
                : vnd(new BigDecimal(raw.netRevenue())
                        .divide(BigDecimal.valueOf(raw.completedOrders()), 0, RoundingMode.HALF_UP)
                        .toBigIntegerExact());
        // Post-completion refunds are 0 by system invariant (COMPLETED orders cannot be cancelled/refunded).
        // ORDER_REFUND entries apply only to CANCELLED pre-shipment orders and are reported separately in refundSummary.
        return new Summary(
                raw.ordersPlaced(),
                raw.completedOrders(),
                raw.cancelledOrders(),
                raw.completedUnitsSold(),
                vnd(raw.grossMerchandiseValue()),
                vnd(raw.voucherDiscountTotal()),
                vnd(raw.shippingFeeTotal()),
                vnd(raw.netRevenue()),
                vnd(raw.completedOrderValue()),
                vnd(raw.netRevenue()),
                aov,
                vnd(raw.pointsRedeemedRevenue()),
                vnd(raw.cashRevenue()));
    }

    static Growth computeGrowth(Summary current, Summary previous) {
        return new Growth(
                growthPct(current.netRevenue().getAmount(), previous.netRevenue().getAmount()),
                growthPct(BigInteger.valueOf(current.completedOrders()), BigInteger.valueOf(previous.completedOrders())),
                growthPct(BigInteger.valueOf(current.ordersPlaced()), BigInteger.valueOf(previous.ordersPlaced())),
                growthPct(BigInteger.valueOf(current.cancelledOrders()), BigInteger.valueOf(previous.cancelledOrders())),
                growthPct(current.completedUnitsSold(), previous.completedUnitsSold()),
                current.averageOrderValue() == null || previous.averageOrderValue() == null
                        ? null
                        : growthPct(current.averageOrderValue().getAmount(), previous.averageOrderValue().getAmount()));
    }

    static BigDecimal growthPct(BigInteger current, BigInteger previous) {
        if (previous == null || previous.signum() == 0) return null;
        return new BigDecimal(current.subtract(previous))
                .multiply(HUNDRED)
                .divide(new BigDecimal(previous), 2, RoundingMode.HALF_UP);
    }

    static BigDecimal sharePct(BigInteger part, BigInteger total) {
        if (total == null || total.signum() == 0) return null;
        return new BigDecimal(part)
                .multiply(HUNDRED)
                .divide(new BigDecimal(total), 2, RoundingMode.HALF_UP);
    }

    private static List<StatusBreakdown> zeroFillStatuses(List<StatusBreakdown> present) {
        Map<OrderStatus, StatusBreakdown> byStatus = new EnumMap<>(OrderStatus.class);
        for (StatusBreakdown item : present) {
            byStatus.put(item.status(), item);
        }
        List<StatusBreakdown> ordered = new ArrayList<>(OrderStatus.values().length);
        for (OrderStatus status : OrderStatus.values()) {
            ordered.add(byStatus.getOrDefault(status,
                    new StatusBreakdown(status, 0L, vnd(BigInteger.ZERO), vnd(BigInteger.ZERO))));
        }
        return List.copyOf(ordered);
    }

    private static List<DailyTrend> zeroFillDailyTrend(
            AdminSalesStatisticsRequest request,
            List<AdminSalesStatisticsQueries.RawDailyTrend> rows) {
        Map<LocalDate, AdminSalesStatisticsQueries.RawDailyTrend> byDay = rows.stream()
                .collect(Collectors.toMap(AdminSalesStatisticsQueries.RawDailyTrend::date, Function.identity()));
        LocalDate start = request.from().atZone(request.timezone()).toLocalDate();
        LocalDate end = request.to().minusNanos(1).atZone(request.timezone()).toLocalDate();
        List<DailyTrend> trend = new ArrayList<>();
        for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
            var item = byDay.get(day);
            trend.add(item == null
                    ? new DailyTrend(day, 0L, vnd(BigInteger.ZERO), vnd(BigInteger.ZERO), BigInteger.ZERO)
                    : new DailyTrend(day, item.completedOrders(), vnd(item.netRevenue()),
                            vnd(item.completedOrderValue()), item.unitsSold()));
        }
        return List.copyOf(trend);
    }

    private static SellingPrice vnd(BigInteger amount) {
        return new SellingPrice(amount == null ? BigInteger.ZERO : amount, "VND");
    }
}
