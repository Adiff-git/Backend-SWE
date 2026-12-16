package com.example.demo.voucher.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demo.voucher.calculator.VoucherCalculator;
import com.example.demo.voucher.converter.VoucherConverter;
import com.example.demo.voucher.exception.InvalidVoucherRequestException;
import com.example.demo.voucher.exception.VoucherAlreadyUsedException;
import com.example.demo.voucher.exception.VoucherCodeInvalidException;
import com.example.demo.voucher.repository.AdminVoucherRepository;
import com.example.demo.voucher.repository.VoucherCustomerUsageRepository;
import com.example.demo.voucher.repository.VoucherEntitlementRepository;
import com.example.demo.voucher.repository.VoucherRepository;
import com.example.demo.voucher.service.impl.VoucherServiceImpl;
import com.example.demo.voucher.validator.VoucherValidator;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VoucherCodeClaimTest {
    private final VoucherRepository definitions = mock(VoucherRepository.class);
    private final VoucherEntitlementRepository grants = mock(VoucherEntitlementRepository.class);
    private final VoucherCustomerUsageRepository usages = mock(VoucherCustomerUsageRepository.class);
    private final AdminVoucherRepository issuer = mock(AdminVoucherRepository.class);
    private final Instant now = Instant.parse("2026-12-09T12:00:00Z");
    private final VoucherServiceImpl service = new VoucherServiceImpl(definitions, grants, usages,
            new VoucherValidator(), new VoucherCalculator(), new VoucherConverter(), Clock.systemUTC(), issuer, org.mockito.Mockito.mock(com.example.demo.voucher.repository.VoucherHoldRepository.class));

    @Test void claimByCode_shouldNormalizeCodeAndGrantClaimableActiveVoucher() {
        definition(true, true, null, null, null, 0);
        when(issuer.issue(5L, 1L, now)).thenReturn(77L);
        var claim = service.claimByCode(1L, "  welcome10 ", now);
        assertThat(claim.getWalletEntitlementId()).isEqualTo(77L);
        assertThat(claim.isCreated()).isTrue();
        verify(definitions).lockDefinitionByCode("WELCOME10");
    }

    @Test void claimByCode_shouldReturnHeldEntitlementEvenWhenNotClaimable() {
        definition(false, true, null, null, null, 0);
        grant("AVAILABLE", 9L);
        var claim = service.claimByCode(1L, "WELCOME10", now);
        assertThat(claim.getWalletEntitlementId()).isEqualTo(9L);
        assertThat(claim.isCreated()).isFalse();
        verify(issuer, never()).issue(anyLong(), anyLong(), any());
    }

    @Test void claimByCode_shouldRejectConsumedEntitlement() {
        definition(true, true, null, null, null, 0);
        grant("CONSUMED", 9L);
        assertThatThrownBy(() -> service.claimByCode(1L, "WELCOME10", now)).isInstanceOf(VoucherAlreadyUsedException.class);
    }

    @Test void claimByCode_shouldTreatUnknownCodeLikeInactiveCode() {
        when(definitions.lockDefinitionByCode("NOPE")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.claimByCode(1L, "nope", now)).isInstanceOf(VoucherCodeInvalidException.class);
    }

    @Test void claimByCode_shouldRejectNonClaimableVoucher() {
        definition(false, true, null, null, null, 0);
        assertThatThrownBy(() -> service.claimByCode(1L, "WELCOME10", now)).isInstanceOf(VoucherCodeInvalidException.class);
    }

    @Test void claimByCode_shouldRejectDisabledScheduledExpiredAndExhaustedVouchers() {
        definition(true, false, null, null, null, 0);
        assertThatThrownBy(() -> service.claimByCode(1L, "WELCOME10", now)).isInstanceOf(VoucherCodeInvalidException.class);
        definition(true, true, now.plusSeconds(1), null, null, 0);
        assertThatThrownBy(() -> service.claimByCode(1L, "WELCOME10", now)).isInstanceOf(VoucherCodeInvalidException.class);
        definition(true, true, null, now, null, 0);
        assertThatThrownBy(() -> service.claimByCode(1L, "WELCOME10", now)).isInstanceOf(VoucherCodeInvalidException.class);
        definition(true, true, null, null, 3L, 3);
        assertThatThrownBy(() -> service.claimByCode(1L, "WELCOME10", now)).isInstanceOf(VoucherCodeInvalidException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"", "   "})
    void claimByCode_shouldRejectEmptyCodeAsBadRequest(String code) {
        assertThatThrownBy(() -> service.claimByCode(1L, code, now)).isInstanceOf(InvalidVoucherRequestException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"WEL COME", "giảm10", "A!"})
    void claimByCode_shouldRejectMalformedCodeWithoutLookup(String code) {
        assertThatThrownBy(() -> service.claimByCode(1L, code, now)).isInstanceOf(VoucherCodeInvalidException.class);
        verify(definitions, never()).lockDefinitionByCode(any());
    }

    private void definition(boolean claimable, boolean enabled, Instant from, Instant until, Long limit, long redeemed) {
        VoucherRepository.DefinitionRow row = mock(VoucherRepository.DefinitionRow.class);
        when(row.getId()).thenReturn(5L);
        when(row.getClaimableByCode()).thenReturn(claimable);
        when(row.getEnabled()).thenReturn(enabled);
        when(row.getValidFrom()).thenReturn(from);
        when(row.getValidUntil()).thenReturn(until);
        when(row.getGlobalUsageLimit()).thenReturn(limit);
        when(row.getRedeemedCount()).thenReturn(redeemed);
        when(row.getPerCustomerUsageLimit()).thenReturn(null);
        when(definitions.lockDefinitionByCode("WELCOME10")).thenReturn(Optional.of(row));
    }

    private void grant(String state, long id) {
        VoucherEntitlementRepository.GrantRow row = mock(VoucherEntitlementRepository.GrantRow.class);
        when(row.getId()).thenReturn(id);
        when(row.getState()).thenReturn(state);
        when(grants.findForVoucher(1L, 5L)).thenReturn(Optional.of(row));
    }
}
