package com.example.demo.voucher.exception;

import com.example.demo.common.exception.ApplicationException;

public class AdminVoucherException extends ApplicationException {
    public AdminVoucherException(int status, String detail) {
        super(status, detail);
    }

    @Override
    public String getCode() {
        return "ADMIN_VOUCHER_ERROR";
    }
}
