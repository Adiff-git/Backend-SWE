package com.example.demo.order.exception;

import com.example.demo.common.exception.ApplicationException;

public final class InvalidSalesRequestException extends ApplicationException {
    public InvalidSalesRequestException() {
        super(400, "Invalid sales report parameters");
    }
}
