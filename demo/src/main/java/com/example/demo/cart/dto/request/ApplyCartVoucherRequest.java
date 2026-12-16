package com.example.demo.cart.dto.request;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;
/** Exactly one of an owned wallet entitlement or an entered voucher code; CartRequestReader enforces the choice. */
@Data
public class ApplyCartVoucherRequest { @Positive private Long walletEntitlementId; @Size(max = 128) private String code; }
