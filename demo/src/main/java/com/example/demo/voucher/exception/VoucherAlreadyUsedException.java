package com.example.demo.voucher.exception;

import com.example.demo.common.exception.ApplicationException;
import org.springframework.http.HttpStatus;

public class VoucherAlreadyUsedException extends ApplicationException {
    public VoucherAlreadyUsedException() {
        super(HttpStatus.CONFLICT, "You have already used this voucher.");
    }

    @Override
    public String getCode() {
        return "VOUCHER_ALREADY_USED";
    }
}
