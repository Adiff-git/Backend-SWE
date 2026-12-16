package com.example.demo.voucher.dto.request;

import com.example.demo.voucher.entity.VoucherDiscountType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Value;

@Value
public class AdminVoucherDefinition {
    @NotNull @Pattern(regexp = "[A-Z0-9_-]{1,64}") String code;
    @NotBlank @Size(max = 200) String title;
    @Size(max = 2000) String description;
    @NotNull VoucherDiscountType discountType;
    @NotNull @Positive BigDecimal discountValue;
    @NotNull BigDecimal minimumSubtotal;
    BigDecimal maximumDiscount;
    Instant validFrom;
    Instant validUntil;
    @Positive Long globalUsageLimit;
    @Positive Long perCustomerUsageLimit;
    @NotNull Boolean enabled;
    /** When true, customers may add this voucher to their wallet by entering its code. */
    @NotNull Boolean claimableByCode;
    /** Optional. When null the voucher applies to all products; otherwise only to products in this category. */
    java.util.UUID categoryId;
}
