package com.example.demo.checkout.dto.response;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.voucher.dto.response.VoucherSnapshot;
import lombok.EqualsAndHashCode;
import lombok.Getter;

@Getter
@EqualsAndHashCode(callSuper = true)
public final class CheckoutOrderReceiptV4 extends CheckoutOrderReceiptV2 {
    private final SellingPrice shippingFee;
    private final Long paymentMethodId;
    private final String note;

    public CheckoutOrderReceiptV4(CheckoutOrderReceipt original, SellingPrice discount, VoucherSnapshot voucher,
            SellingPrice shippingFee, Long paymentMethodId, String note) {
        super(original, discount, voucher);
        this.shippingFee = shippingFee;
        this.paymentMethodId = paymentMethodId;
        this.note = note;
    }
}
