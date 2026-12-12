package com.example.demo.cart.service;

import com.example.demo.cart.dto.response.CheckoutCartSeed;
import java.util.List;

public interface CartCheckoutService {
    CheckoutCartSeed getCheckoutCartSeed(Long owner);
    void consumeCheckoutItems(Long owner, CheckoutCartSeed seed, List<CheckoutCartSeed.Row> included);
    /** Under the cart lock: true when any of the lines is held by an active checkout payment session. */
    boolean anyLineHeld(List<Long> cartItemIds);
    /** Removes bought lines that still have the bought quantity. Edited, recreated and unrelated lines stay. */
    void consumeBoughtItems(Long owner, java.util.Map<Long, Integer> quantitiesByCartItemId);
    /** Clears the cart's voucher selection only when it is still the consumed entitlement. */
    void clearVoucherIfSelected(Long owner, Long entitlementId);
    void clearCheckoutVoucher(Long owner, CheckoutCartSeed seed);
}
