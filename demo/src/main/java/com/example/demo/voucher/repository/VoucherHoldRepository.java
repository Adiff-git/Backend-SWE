package com.example.demo.voucher.repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Voucher capacity temporarily held by active VNPAY checkout sessions. Read under the voucher definition and usage locks. */
public interface VoucherHoldRepository extends Repository<com.example.demo.voucher.entity.VoucherEntitlement, Long> {
    @Query(value = "SELECT COUNT(*) FROM checkout_holds h JOIN voucher_entitlements e ON e.id=h.voucher_entitlement_id "
            + "WHERE h.state='ACTIVE' AND e.voucher_id=:voucher", nativeQuery = true)
    long heldGlobal(long voucher);

    @Query(value = "SELECT COUNT(*) FROM checkout_holds h JOIN voucher_entitlements e ON e.id=h.voucher_entitlement_id "
            + "WHERE h.state='ACTIVE' AND e.voucher_id=:voucher AND e.customer_id=:customer", nativeQuery = true)
    long heldCustomer(long voucher, long customer);

    @Query(value = "SELECT COUNT(*) FROM checkout_holds WHERE state='ACTIVE' AND voucher_entitlement_id=:entitlement", nativeQuery = true)
    long heldEntitlement(long entitlement);
}
