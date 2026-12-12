package com.example.demo.checkout.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.exception.CheckoutKeyConflictException;
import com.example.demo.checkout.validator.CheckoutValidator;
import com.example.demo.config.CheckoutIntegrationSupport;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** T021 / V04: the shared key claim commits with the receipt, rolls back with a rejection and blocks other requests. */
class CheckoutRequestRegistryIT extends CheckoutIntegrationSupport {
    @Autowired CheckoutService checkout;
    @Autowired CheckoutValidator validator;

    @AfterEach void clean() { jdbc.execute("TRUNCATE users CASCADE"); }

    private CheckoutRequest cod(BigDecimal points) { return new CheckoutRequest(fixture.address(), 1L, null, points); }

    @Test
    void acceptedCheckout_shouldCommitOneClaimPointingAtItsReceipt() {
        var response = checkout.checkout(fixture.owner(), "Registry_accepted_key1", cod(null));
        var claim = jdbc.queryForMap("SELECT * FROM checkout_requests WHERE idempotency_key='Registry_accepted_key1'");
        assertThat(claim.get("payment_method_id")).isEqualTo(1L);
        assertThat(claim.get("points_to_use")).isEqualTo(0L);
        assertThat(claim.get("fingerprint_version")).isEqualTo(4);
        assertThat(claim.get("request_fingerprint")).isEqualTo(validator.fingerprint(cod(null)));
        assertThat(claim.get("receipt_id")).isEqualTo(jdbc.queryForObject(
                "SELECT id FROM checkout_receipts WHERE order_id=?", Long.class, response.getOrder().getId()));
        assertThat(checkout.checkout(fixture.owner(), "Registry_accepted_key1", cod(null)).getOrder().getId())
                .isEqualTo(response.getOrder().getId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_requests", Long.class)).isEqualTo(1);
    }

    @Test
    void rejectedCheckout_shouldLeaveNoClaimSoTheKeyCanBeRetriedAfterCorrection() {
        assertThatThrownBy(() -> checkout.checkout(fixture.owner(), "Registry_rejected_key", cod(new BigDecimal("999999"))))
                .isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_requests", Long.class)).isZero();
        assertThat(checkout.checkout(fixture.owner(), "Registry_rejected_key", cod(null)).getOrder().getId()).isPositive();
    }

    @Test
    void claimWithoutReceipt_shouldConflictWithADifferentRequestUnderTheSameKey() {
        Long vnpay = jdbc.queryForObject("SELECT id FROM payment_methods WHERE code='VNPAY'", Long.class);
        CheckoutRequest online = new CheckoutRequest(fixture.address(), vnpay, null, null);
        jdbc.update("INSERT INTO checkout_requests(user_id,idempotency_key,fingerprint_version,request_fingerprint,payment_method_id,created_at) "
                + "VALUES (?,?,6,?,?,?)", fixture.owner(), "Registry_online_key_1", validator.fingerprint(online), vnpay,
                Timestamp.from(Instant.now()));
        // The same key with another method (or any other payload) is a conflict, not a second checkout.
        assertThatThrownBy(() -> checkout.checkout(fixture.owner(), "Registry_online_key_1", cod(null)))
                .isInstanceOf(CheckoutKeyConflictException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
    }
}
