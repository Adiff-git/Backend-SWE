package com.example.demo.voucher.dto.response;

import lombok.Value;

/** Result of entering a voucher code: the wallet entitlement and whether this request created it. */
@Value
public class VoucherCodeClaim {
    long walletEntitlementId;
    boolean created;
}
