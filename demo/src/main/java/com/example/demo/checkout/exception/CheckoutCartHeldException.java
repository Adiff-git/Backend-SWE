package com.example.demo.checkout.exception;

import com.example.demo.common.exception.ApplicationException;

/** A selected cart line is held by another active payment session. The whole checkout is rejected. */
public class CheckoutCartHeldException extends ApplicationException {
    public CheckoutCartHeldException() { super(409, "A cart item is held by a checkout awaiting payment"); }
    @Override public String getCode() { return "CHECKOUT_CART_HELD"; }
}
