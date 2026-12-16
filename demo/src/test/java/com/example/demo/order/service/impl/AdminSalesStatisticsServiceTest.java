package com.example.demo.order.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.order.dto.response.AdminSalesStatistics;
import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.repository.AdminSalesStatisticsQueries;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdminSalesStatisticsServiceTest {

    @Test
    void aovIsNullWhenNoCompletedOrdersAndExactWhenPresent() {
        var empty = new AdminSalesStatisticsQueries.RawSummary(
                2, 0, 1, BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO,
                BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO);
        assertThat(AdminSalesStatisticsService.toSummary(empty).averageOrderValue()).isNull();

        var populated = new AdminSalesStatisticsQueries.RawSummary(
                5, 3, 1, BigInteger.valueOf(6), BigInteger.valueOf(1_000_000), BigInteger.valueOf(100_000),
                BigInteger.valueOf(90_000), BigInteger.valueOf(900_000), BigInteger.valueOf(990_000),
                BigInteger.valueOf(50_000), BigInteger.valueOf(940_000), BigInteger.ZERO, BigInteger.ZERO);
        var summary = AdminSalesStatisticsService.toSummary(populated);
        assertThat(summary.averageOrderValue().getAmount()).isEqualTo(BigInteger.valueOf(300_000));
        assertThat(summary.netRevenue().getAmount()).isEqualTo(BigInteger.valueOf(900_000));
        assertThat(summary.netRevenueAfterRefunds().getAmount()).isEqualTo(BigInteger.valueOf(900_000));
    }

    @Test
    void growthPctAndSharePctHandleZeroDenominatorSafely() {
        assertThat(AdminSalesStatisticsService.growthPct(BigInteger.TEN, BigInteger.ZERO)).isNull();
        assertThat(AdminSalesStatisticsService.growthPct(BigInteger.valueOf(150), BigInteger.valueOf(100)))
                .isEqualByComparingTo(new BigDecimal("50.00"));
        assertThat(AdminSalesStatisticsService.sharePct(BigInteger.TEN, BigInteger.ZERO)).isNull();
        assertThat(AdminSalesStatisticsService.sharePct(BigInteger.valueOf(25), BigInteger.valueOf(100)))
                .isEqualByComparingTo(new BigDecimal("25.00"));
    }

    @Test
    void csvExporterNeutralizesFormulasAndIncludesUtf8Bom() {
        assertThat(AdminSalesCsvExporter.cell("=SUM(A1:A2)")).isEqualTo("'=SUM(A1:A2)");
        assertThat(AdminSalesCsvExporter.cell("+1+1")).isEqualTo("'+1+1");
        assertThat(AdminSalesCsvExporter.cell("+15.50")).isEqualTo("'+15.50");
        assertThat(AdminSalesCsvExporter.cell("-cmd")).isEqualTo("'-cmd");
        assertThat(AdminSalesCsvExporter.cell("-2+3")).isEqualTo("'-2+3");
        assertThat(AdminSalesCsvExporter.cell("-007")).isEqualTo("'-007");
        assertThat(AdminSalesCsvExporter.cell("-15.50")).isEqualTo("-15.50");
        assertThat(AdminSalesCsvExporter.cell("-100")).isEqualTo("-100");
        assertThat(AdminSalesCsvExporter.cell("0")).isEqualTo("0");
        assertThat(AdminSalesCsvExporter.cell("@evil")).isEqualTo("'@evil");
        assertThat(AdminSalesCsvExporter.cell("MacBook, \"Pro\"")).isEqualTo("\"MacBook, \"\"Pro\"\"\"");

        var zero = new SellingPrice(BigInteger.ZERO, "VND");
        var summary = new AdminSalesStatistics.Summary(1, 1, 0, BigInteger.ONE, zero, zero, zero, zero, zero, zero, zero, zero, zero);
        var negativeGrowth = new AdminSalesStatistics.Growth(
                new BigDecimal("-15.50"), new BigDecimal("-25.00"), new BigDecimal("0.00"),
                new BigDecimal("10.00"), new BigDecimal("-5.25"), null);
        var comparison = new AdminSalesStatistics.PeriodComparison(
                new AdminSalesStatistics.Period(Instant.parse("2026-11-30T00:00:00Z"), Instant.parse("2026-12-01T00:00:00Z"), "UTC"),
                summary, negativeGrowth);
        var stats = new AdminSalesStatistics(
                new AdminSalesStatistics.Period(Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-02T00:00:00Z"), "UTC"),
                Instant.parse("2026-12-02T00:00:00Z"),
                summary,
                new AdminSalesStatistics.RefundSummary(0, zero, 0, zero, 0, zero),
                List.of(new AdminSalesStatistics.PaymentMethodBreakdown("COD", 1, zero, zero)),
                List.of(new AdminSalesStatistics.StatusBreakdown(OrderStatus.COMPLETED, 1, zero, zero)),
                comparison,
                new AdminSalesStatistics.UnlinkedProducts(BigInteger.ZERO, zero, null),
                List.of(new AdminSalesStatistics.DailyTrend(LocalDate.of(2026, 12, 1), 1, zero, zero, BigInteger.ONE)),
                new AdminSalesStatistics.ProductPage(List.of(new AdminSalesStatistics.Product(
                        UUID.randomUUID(), "=Malicious Product", "-SKU+1", "PUBLISHED", BigInteger.TEN, BigInteger.ONE, zero, new BigDecimal("100.00"))),
                        0, 20, 1, 1));

        String csv = new String(new AdminSalesCsvExporter().export(stats), StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFFSection,Metric,Value,Currency_Or_Unit\n");
        assertThat(csv).contains("Comparison,Net Revenue Growth,-15.50,%\n");
        assertThat(csv).doesNotContain("'-15.50");
        assertThat(csv).contains("'=Malicious Product");
        assertThat(csv).contains("'-SKU+1");
    }
}
