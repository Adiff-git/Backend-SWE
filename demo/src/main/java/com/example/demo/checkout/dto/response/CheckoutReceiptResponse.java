package com.example.demo.checkout.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.Value;

@Value
public class CheckoutReceiptResponse {
    @Schema(description = "New orders include shipping fee, payment method ID and note. Replays retain the original receipt shape.",
            anyOf = {CheckoutOrderReceiptV4.class, CheckoutOrderReceiptV2.class, CheckoutOrderReceipt.class})
    CheckoutOrderReceipt order;
    List<SkippedCheckoutItem> skippedItems;

    public CheckoutReceiptResponse(CheckoutOrderReceipt order, List<SkippedCheckoutItem> skippedItems) {
        this.order = order;
        this.skippedItems = List.copyOf(skippedItems);
    }
}
