package com.example.demo.store.service;

import java.util.List;
import java.util.Map;

/**
 * Port allowing the store settings module to inspect and toggle configured payment methods
 * without introducing a circular dependency on the checkout module.
 */
public interface StorePaymentMethodPort {
    List<ConfiguredPaymentMethod> listAll();

    /** Updates active flags for the provided payment method codes; returns unknown codes if any. */
    List<String> updateActiveFlags(Map<String, Boolean> activeByCode);

    record ConfiguredPaymentMethod(String code, String name, boolean enabled, boolean integrationAvailable) {}
}
