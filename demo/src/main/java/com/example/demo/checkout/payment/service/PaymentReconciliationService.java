package com.example.demo.checkout.payment.service;

public interface PaymentReconciliationService {
    /** Claims and processes due jobs. Provider calls run outside transactions. Returns how many jobs were processed. */
    int runDue(String workerId, int limit);
}
