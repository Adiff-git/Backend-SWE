package com.example.demo.checkout.dto.response;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.voucher.dto.response.VoucherSnapshot;
import lombok.EqualsAndHashCode;
import lombok.Getter;

/** A receipt for an order paid partly with store points. The two amounts add up to the payable total. */
@Getter
@EqualsAndHashCode(callSuper = true)
public final class CheckoutOrderReceiptV5 extends CheckoutOrderReceiptV4 {
    private final SellingPrice pointsUsedVnd;
    private final SellingPrice cashPayableVnd;

    public CheckoutOrderReceiptV5(CheckoutOrderReceiptV4 original, SellingPrice pointsUsedVnd, SellingPrice cashPayableVnd) {
        super(original, original.getVoucherDiscount(), original.getVoucher(), original.getShippingFee(),
                original.getPaymentMethodId(), original.getNote());
        this.pointsUsedVnd = pointsUsedVnd;
        this.cashPayableVnd = cashPayableVnd;
    }
}
