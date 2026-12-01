package com.example.demo.user.controller.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.user.exception.AdminCustomerException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

class AdminCustomerRequestReaderTest {
    private final AdminCustomerRequestReader reader = new AdminCustomerRequestReader();

    @ParameterizedTest
    @CsvSource({"page,-1", "page,2147483647", "size,101", "size,0", "status,LOCKED", "sort,arbitrary",
        "id,9223372036854775808", "from,2026-01-01", "to,2026-01-01T00:00:00.000000001Z"})
    void filter_shouldRejectInvalidValues(String field, String value) {
        var request = new MockHttpServletRequest();
        request.addParameter(field, value);
        assertThatThrownBy(() -> reader.filter(request)).isInstanceOf(AdminCustomerException.class);
    }

    @Test
    void filter_shouldReturnDefaultsAndRejectRepeats() {
        var request = new MockHttpServletRequest();
        assertThat(reader.filter(request).page()).isZero();
        assertThat(reader.filter(request).size()).isEqualTo(20);
        request.addParameter("username", "first", "second");
        assertThatThrownBy(() -> reader.filter(request)).isInstanceOf(AdminCustomerException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"status\":\"ACTIVE\",\"reason\":\"r\",\"internalNote\":\"n\"}",
        "{\"status\":\"SUSPENDED\",\"reason\":\"r\",\"internalNote\":\" \"}",
        "{\"status\":\"SUSPENDED\",\"reason\":\"r\",\"internalNote\":\"n\",\"role\":\"ADMIN\"}",
        "{\"status\":\"SUSPENDED\",\"reason\":\"r\",\"internalNote\":\"n\",\"reason\":\"duplicate\"}"})
    void suspension_shouldRejectUnsupportedOrAmbiguousRequests(String body) {
        var request = new MockHttpServletRequest();
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> reader.status(request)).isInstanceOf(AdminCustomerException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"status\":\"ACTIVE\",\"verificationCaseReference\":\"CASE-1\"}",
        "{\"status\":\"ACTIVE\",\"identityVerified\":false,\"verificationCaseReference\":\"CASE-1\"}",
        "{\"status\":\"ACTIVE\",\"identityVerified\":\"true\",\"verificationCaseReference\":\"CASE-1\"}",
        "{\"status\":\"ACTIVE\",\"identityVerified\":true}",
        "{\"status\":\"ACTIVE\",\"identityVerified\":true,\"verificationCaseReference\":\" \"}",
        "{\"status\":\"ACTIVE\",\"identityVerified\":true,\"verificationCaseReference\":\"CASE\\u0000\"}",
        "{\"status\":\"ACTIVE\",\"identityVerified\":true,\"verificationCaseReference\":\"CASE\\n1\"}",
        "{\"status\":\"ACTIVE\",\"identityVerified\":true,\"verificationCaseReference\":\"CASE-1\",\"actorId\":1}",
        "{\"status\":\"ACTIVE\",\"identityVerified\":true,\"verificationCaseReference\":\"CASE-1\",\"evidence\":\"document\"}"
    })
    void reactivation_shouldRejectMissingOrInvalidVerification(String body) {
        var request = new MockHttpServletRequest();
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> reader.status(request)).isInstanceOf(AdminCustomerException.class);
    }

    @Test
    void reactivation_shouldTrimReferenceAndRejectOverlongValues() {
        var request = new MockHttpServletRequest();
        request.setContent(("{\"status\":\"ACTIVE\",\"identityVerified\":true,\"verificationCaseReference\":\"  CASE-9  \"}")
                .getBytes(StandardCharsets.UTF_8));
        assertThat(reader.status(request)).isEqualTo(
                new com.example.demo.user.dto.request.CustomerReactivation(true, "CASE-9"));
        assertThatThrownBy(() -> new com.example.demo.user.dto.request.CustomerReactivation(true, "x".repeat(129)))
                .isInstanceOf(AdminCustomerException.class);
    }
}
