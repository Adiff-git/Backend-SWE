package com.example.demo.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.example.demo.order.dto.request.AdminSalesRequest;
import com.example.demo.order.dto.response.AdminSalesOverview.ProductPage;
import com.example.demo.order.repository.AdminSalesQueries;
import com.example.demo.order.repository.AdminSalesQueries.CompletionDay;
import com.example.demo.order.repository.AdminSalesQueries.Events;
import com.example.demo.order.service.impl.AdminSalesService;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class AdminSalesServiceTest {
    private final AdminSalesQueries queries = mock(AdminSalesQueries.class);
    private final AdminSalesService service = new AdminSalesService(queries);
    private final Instant from = Instant.parse("2026-12-01T23:00:00Z");
    private final Instant to = Instant.parse("2026-12-04T00:00:00Z");
    private final AdminSalesRequest request = new AdminSalesRequest(from, to, 0, 20, AdminSalesRequest.Sort.UNITS, null, null);

    @Test
    void overview_shouldFillMissingDaysAndReconcileLosslessTotals() {
        var amount = new BigInteger("9234567890123456789000000001");
        var units = new BigInteger("4294967294");
        when(queries.events(request)).thenReturn(new Events(1, 3));
        when(queries.completions(request)).thenReturn(List.of(
                new CompletionDay(LocalDate.of(2026, 12, 3), 2, amount, units, BigInteger.TWO, BigInteger.TEN)));
        when(queries.products(request)).thenReturn(new ProductPage(List.of(), 0, 20, 0, 0));

        var report = service.overview(request, to);
        assertThat(report.dailyTrend()).hasSize(3);
        assertThat(report.dailyTrend().getFirst().completedOrderValue().getAmount()).isZero();
        assertThat(report.dailyTrend().get(1).date()).isEqualTo(LocalDate.of(2026, 12, 2));
        assertThat(report.dailyTrend().getLast().completedOrderValue().getAmount()).isEqualTo(amount);
        assertThat(report.completedOrderValue().getAmount()).isEqualTo(amount);
        assertThat(report.completedUnitsSold()).isEqualTo(units);
        assertThat(report.completedOrders()).isEqualTo(2);
        assertThat(report.ordersPlaced()).isOne();
        assertThat(report.cancelledOrders()).isEqualTo(3);
        assertThat(report.unlinkedProducts().merchandiseSalesValue().getAmount()).isEqualTo(BigInteger.TEN);
    }
}
