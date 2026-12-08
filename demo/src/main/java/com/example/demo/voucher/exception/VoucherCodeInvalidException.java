package com.example.demo.voucher.exception;

import com.example.demo.common.exception.ApplicationException;
import org.springframework.http.HttpStatus;

/**
 * One response for every code that cannot be claimed: unknown, not claimable, disabled, scheduled, expired or
 * exhausted. It never reveals whether the code exists.
 */
public class VoucherCodeInvalidException extends ApplicationException {
    public VoucherCodeInvalidException() {
        super(HttpStatus.UNPROCESSABLE_ENTITY, "The voucher code is not valid.");
    }

    @Override
    public String getCode() {
        return "VOUCHER_CODE_INVALID";
    }
}
