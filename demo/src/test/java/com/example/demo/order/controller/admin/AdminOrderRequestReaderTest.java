package com.example.demo.order.controller.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.exception.InvalidOrderRequestException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

class AdminOrderRequestReaderTest {
    private final AdminOrderRequestReader reader = new AdminOrderRequestReader();

    @Test
    void filter_shouldDefaultAndRejectRepeatedParameters() {
        var request = new MockHttpServletRequest();
        var defaults = reader.filter(request);
        assertThat(defaults.page()).isZero();
        assertThat(defaults.size()).isEqualTo(20);
        assertThat(defaults.sort()).isEqualTo("newest");
        request.addParameter("status", "PENDING", "CONFIRMED");
        assertThatThrownBy(() -> reader.filter(request)).isInstanceOf(InvalidOrderRequestException.class);
    }

    @ParameterizedTest
    @CsvSource({"page,-1", "page,2147483648", "page,2147483647", "size,101", "size,0",
            "status,CLOSED", "sort,random", "from,2026-01-01", "to,2026-01-01T00:00:00.000000001Z"})
    void filter_shouldRejectInvalidValues(String name, String value) {
        var request = new MockHttpServletRequest();
        request.addParameter(name, value);
        assertThatThrownBy(() -> reader.filter(request)).isInstanceOf(InvalidOrderRequestException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "null", "{\"status\":5}", "{\"status\":\"PENDING\"}", "{\"status\":\"FAILED\"}",
        "{\"status\":\"CONFIRMED\",\"reason\":null}", "{\"status\":\"SHIPPING\",\"reason\":\"track\"}",
        "{\"status\":\"COMPLETED\",\"reason\":null}", "{\"status\":\"CANCELLED\",\"actorId\":1}",
        "{\"status\":\"CANCELLED\",\"reason\":\"bad\\u0000null\"}",
        "{\"status\":\"CANCELLED\",\"status\":\"COMPLETED\"}", "{\"status\":\"CANCELLED\"}{}"})
    void status_shouldRejectUnsupportedOrAmbiguousInput(String body) {
        assertThatThrownBy(() -> reader.status(body.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(InvalidOrderRequestException.class);
    }

    @Test
    void status_shouldAcceptForwardProgressionCommands() {
        assertThat(reader.status("{\"status\":\"CONFIRMED\"}".getBytes(StandardCharsets.UTF_8)).status())
                .isEqualTo(OrderStatus.CONFIRMED);
        assertThat(reader.status("{\"status\":\"SHIPPING\"}".getBytes(StandardCharsets.UTF_8)).status())
                .isEqualTo(OrderStatus.SHIPPING);
        assertThat(reader.status("{\"status\":\"COMPLETED\"}".getBytes(StandardCharsets.UTF_8)).status())
                .isEqualTo(OrderStatus.COMPLETED);
    }

    @Test
    void status_shouldReuseCancellationNormalization() {
        var command = reader.status("{\"status\":\"CANCELLED\",\"reason\":\"  requested  \"}"
                .getBytes(StandardCharsets.UTF_8));
        assertThat(command.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(command.cancellation().getReason()).isEqualTo("requested");
    }
}
