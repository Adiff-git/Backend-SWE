package com.example.demo.checkout.exception;

import com.example.demo.common.exception.ApplicationException;

public class VnpayAmountOutOfRangeException extends ApplicationException {
    public VnpayAmountOutOfRangeException() { super(422, "VNPAY cash payable must be between 5,000 and 50,000,000 VND"); }
    @Override public String getCode() { return "VNPAY_AMOUNT_OUT_OF_RANGE"; }
}
