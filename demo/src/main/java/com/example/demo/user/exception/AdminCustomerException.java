package com.example.demo.user.exception;

import com.example.demo.common.exception.ApplicationException;

public final class AdminCustomerException extends ApplicationException {
    public AdminCustomerException(int status, String message) {
        super(status, message);
    }
}
