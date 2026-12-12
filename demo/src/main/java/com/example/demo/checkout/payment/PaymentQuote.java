package com.example.demo.checkout.payment;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.catalog.dto.response.VariantPricing;
import com.example.demo.order.dto.request.CreateOrderCommand;
import com.example.demo.voucher.dto.response.CheckoutVoucherQuote;
import com.example.demo.voucher.dto.response.VoucherSnapshot;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The immutable quote behind a payment session. It carries everything needed to create the order at capture time,
 * at the prices, address and voucher terms the buyer was shown, regardless of later catalog or cart changes.
 */
public record PaymentQuote(long addressId, String recipientName, String recipientPhone, String deliveryAddress, String note,
        long shippingFee, long merchandiseTotal, long voucherDiscount, long payable, long paymentMethodId,
        List<Item> items, Long voucherUsageId, String voucherSnapshot, List<Long> consumedCartItemIds) {

    public record Item(long cartItemId, UUID productId, UUID variantId, String productName, String sku,
            Map<String, String> options, int quantity, BigInteger unitPrice, BigInteger lineTotal,
            BigInteger originalPrice, BigInteger directDiscount, BigDecimal salePercentage, Instant pricedAt,
            Instant saleStartsAt, Instant saleEndsAt) {}

    public static PaymentQuote of(long addressId, CreateOrderCommand command, CheckoutVoucherQuote voucher, String voucherJson,
            List<Long> consumedCartItemIds) {
        List<Item> items = command.getItems().stream().map(i -> {
            VariantPricing p = i.getPricing();
            return new Item(i.getCartItemId(), i.getProductId(), i.getVariantId(), i.getProductName(), i.getSku(), i.getOptions(),
                    i.getQuantity(), i.getUnitPrice(), i.getLineTotal(), p.getOriginalPrice().getAmount(),
                    p.getDirectUnitDiscount().getAmount(), p.getSalePercentage(), p.getPricedAt(), p.getSaleStartsAt(), p.getSaleEndsAt());
        }).toList();
        return new PaymentQuote(addressId, command.getRecipientName(), command.getRecipientPhone(), command.getDeliveryAddress(),
                command.getNote(), command.getShippingFee().longValueExact(), command.getMerchandiseTotal().longValueExact(),
                command.getVoucherDiscount().longValueExact(), command.getPayableTotal().longValueExact(), command.getPaymentMethodId(),
                items, voucher == null ? null : voucher.getUsageId(), voucherJson, consumedCartItemIds);
    }

    /** The confirmed order to create when the capture is verified. Pricing keeps the quote time; placement is {@code placedAt}. */
    public CreateOrderCommand toCommand(long owner, Instant placedAt, long pointsUsedVnd, VoucherSnapshot snapshot) {
        List<CreateOrderCommand.Item> lines = items.stream().map(i -> new CreateOrderCommand.Item(i.cartItemId(), i.productId(),
                i.variantId(), i.productName(), i.sku(), i.options(), i.quantity(), i.unitPrice(), i.lineTotal(),
                new VariantPricing(new SellingPrice(i.originalPrice(), "VND"), new SellingPrice(i.unitPrice(), "VND"),
                        new SellingPrice(i.directDiscount(), "VND"), i.salePercentage(), i.pricedAt(), i.saleStartsAt(), i.saleEndsAt()))).toList();
        return new CreateOrderCommand(owner, placedAt, recipientName, recipientPhone, deliveryAddress, lines,
                BigInteger.valueOf(merchandiseTotal), BigInteger.valueOf(voucherDiscount), BigInteger.valueOf(payable), snapshot,
                BigInteger.valueOf(shippingFee), paymentMethodId, note, pointsUsedVnd, "CONFIRMED");
    }

    /** The reserved voucher terms, redeemed at {@code event} (the placement time) rather than the quote time. */
    public CheckoutVoucherQuote voucherQuote(long owner, VoucherSnapshot quoted, Instant event) {
        if (quoted == null) return null;
        VoucherSnapshot at = new VoucherSnapshot(quoted.getWalletEntitlementId(), quoted.getVoucherId(), quoted.getCode(),
                quoted.getTitle(), quoted.getDiscountType(), quoted.getDiscountValue(), quoted.getMinimumSubtotal(),
                quoted.getMaximumDiscount(), quoted.getCalculationBase(), quoted.getAppliedDiscount(), event);
        return new CheckoutVoucherQuote(owner, voucherUsageId, BigInteger.valueOf(merchandiseTotal), event, at);
    }
}
