package com.example.demo.order.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.order.controller.admin.AdminSalesRequestReader;
import com.example.demo.order.dto.request.AdminSalesRequest.Sort;
import com.example.demo.order.exception.InvalidSalesRequestException;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

class AdminSalesRequestReaderTest {
    private static final Instant NOW = Instant.parse("2026-12-01T06:00:00Z");
    private final AdminSalesRequestReader reader = new AdminSalesRequestReader();

    @Test
    void read_shouldDefaultToUtcCalendarWindowAndBoundedProductPage() {
        var report = reader.read(new MockHttpServletRequest(), NOW);
        assertThat(report.from()).isEqualTo(Instant.parse("2026-11-02T00:00:00Z"));
        assertThat(report.to()).isEqualTo(NOW);
        assertThat(report.page()).isZero();
        assertThat(report.size()).isEqualTo(20);
        assertThat(report.sort()).isEqualTo(Sort.UNITS);
    }

    @Test
    void read_shouldNormalizeOffsetAndRejectEqualOrReverseIntervals() {
        var request = new MockHttpServletRequest();
        request.setParameter("from", "2026-12-01T07:00:00+07:00");
        request.setParameter("to", "2026-12-01T13:00:00+07:00");
        assertThat(reader.read(request, NOW).to()).isEqualTo(NOW);
        request.setParameter("to", "2026-12-01T00:00:00Z");
        assertThatThrownBy(() -> reader.read(request, NOW)).isInstanceOf(InvalidSalesRequestException.class);
        request.setParameter("to", "2026-11-30T23:59:59Z");
        assertThatThrownBy(() -> reader.read(request, NOW)).isInstanceOf(InvalidSalesRequestException.class);
    }

    @Test
    void read_shouldBoundIntersectingUtcDatesAndRespectExclusiveEnd() {
        var request = new MockHttpServletRequest();
        request.addParameter("from", "2024-01-01T23:59:59Z");
        request.setParameter("to", "2025-01-01T00:00:00Z");
        assertThat(reader.read(request, NOW).page()).isZero();
        request.setParameter("to", "2025-01-01T00:00:00.000001Z");
        assertThatThrownBy(() -> reader.read(request, NOW)).isInstanceOf(InvalidSalesRequestException.class);
    }

    @ParameterizedTest
    @CsvSource({"from,2026-12-01T00:00:00Z", "timezone,Asia/Ho_Chi_Minh", "page,2147483648", "page,501",
        "page,-1", "size,101", "size,0", "sort,revenue", "categoryId,1-1-1-1-1", "q,''"})
    void read_shouldRejectInvalidOrUnknownFields(String key, String value) {
        var request = new MockHttpServletRequest();
        request.addParameter(key, value);
        assertThatThrownBy(() -> reader.read(request, NOW)).isInstanceOf(InvalidSalesRequestException.class);
    }

    @Test
    void read_shouldRejectMissingOffsetSubMicrosecondsRepeatedParametersAndBodies() {
        var request = new MockHttpServletRequest();
        request.addParameter("from", "2026-11-30T00:00:00");
        request.addParameter("to", "2026-12-01T00:00:00Z");
        assertThatThrownBy(() -> reader.read(request, NOW)).isInstanceOf(InvalidSalesRequestException.class);
        request.setParameter("from", "2026-11-30T00:00:00.000000001Z");
        assertThatThrownBy(() -> reader.read(request, NOW)).isInstanceOf(InvalidSalesRequestException.class);
        request.setParameter("from", "2026-11-30T00:00:00Z");
        request.addParameter("from", "2026-11-29T00:00:00Z");
        assertThatThrownBy(() -> reader.read(request, NOW)).isInstanceOf(InvalidSalesRequestException.class);
        request.removeAllParameters();
        request.setContent(new byte[] {1});
        assertThatThrownBy(() -> reader.read(request, NOW)).isInstanceOf(InvalidSalesRequestException.class);
    }
}
