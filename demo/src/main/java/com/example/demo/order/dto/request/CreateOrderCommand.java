package com.example.demo.order.dto.request;

import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.Value;

@Value
public class CreateOrderCommand {
    Long customerId;
    Instant placedAt;
    String recipientName;
    String recipientPhone;
    String deliveryAddress;
    List<Item> items;
    BigInteger merchandiseTotal;
    BigInteger voucherDiscount;
    BigInteger payableTotal;
    com.example.demo.voucher.dto.response.VoucherSnapshot voucherSnapshot;
    BigInteger shippingFee;
    Long paymentMethodId;
    String note;
    long pointsUsedVnd;
    /** {@code PENDING} for COD; {@code CONFIRMED} for an order created from a verified VNPAY capture. */
    String status;

    public CreateOrderCommand(Long customerId, Instant placedAt, String name, String phone, String address,
            List<Item> items, BigInteger total) {
        this(customerId, placedAt, name, phone, address, items, total, BigInteger.ZERO, total, null);
    }
    public CreateOrderCommand(Long customerId, Instant placedAt, String name, String phone, String address,
            List<Item> items, BigInteger total, BigInteger discount, BigInteger payable,
            com.example.demo.voucher.dto.response.VoucherSnapshot snapshot) {
        this(customerId, placedAt, name, phone, address, items, total, discount, payable, snapshot, BigInteger.ZERO, null, null);
    }

    public CreateOrderCommand(Long customerId, Instant placedAt, String name, String phone, String address,
            List<Item> items, BigInteger total, BigInteger discount, BigInteger payable,
            com.example.demo.voucher.dto.response.VoucherSnapshot snapshot, BigInteger shippingFee, Long paymentMethodId, String note) {
        this(customerId, placedAt, name, phone, address, items, total, discount, payable, snapshot, shippingFee, paymentMethodId, note, 0L);
    }

    /** {@code pointsUsedVnd} of the payable total is paid with store points. The rest is payable in cash. */
    public CreateOrderCommand(Long customerId, Instant placedAt, String name, String phone, String address,
            List<Item> items, BigInteger total, BigInteger discount, BigInteger payable,
            com.example.demo.voucher.dto.response.VoucherSnapshot snapshot, BigInteger shippingFee, Long paymentMethodId, String note,
            long pointsUsedVnd) {
        this(customerId, placedAt, name, phone, address, items, total, discount, payable, snapshot, shippingFee, paymentMethodId, note,
                pointsUsedVnd, "PENDING");
    }

    public CreateOrderCommand(Long customerId, Instant placedAt, String name, String phone, String address,
            List<Item> items, BigInteger total, BigInteger discount, BigInteger payable,
            com.example.demo.voucher.dto.response.VoucherSnapshot snapshot, BigInteger shippingFee, Long paymentMethodId, String note,
            long pointsUsedVnd, String status) {
        this.status = status;
        this.pointsUsedVnd = pointsUsedVnd;
        this.shippingFee = shippingFee;
        this.paymentMethodId = paymentMethodId;
        this.note = note;
        this.voucherDiscount=discount;
        this.payableTotal=payable;
        this.voucherSnapshot=snapshot;
        this.customerId = customerId;
        this.placedAt = placedAt;
        this.recipientName = name;
        this.recipientPhone = phone;
        this.deliveryAddress = address;
        this.items = List.copyOf(items);
        this.merchandiseTotal = total;
    }

    @Value
    public static class Item {
        Long cartItemId;
        UUID productId;
        UUID variantId;
        String productName;
        String sku;
        Map<String, String> options;
        int quantity;
        BigInteger unitPrice;
        BigInteger lineTotal;
        com.example.demo.catalog.dto.response.VariantPricing pricing;

        public Item(Long cartItemId, UUID productId, UUID variantId, String productName, String sku,
                Map<String, String> options, int quantity, BigInteger unitPrice, BigInteger lineTotal) {
            this(cartItemId, productId, variantId, productName, sku, options, quantity, unitPrice, lineTotal, null);
        }
        public Item(Long cartItemId, UUID productId, UUID variantId, String productName, String sku,
                Map<String, String> options, int quantity, BigInteger unitPrice, BigInteger lineTotal,
                com.example.demo.catalog.dto.response.VariantPricing pricing) {
            this.pricing = pricing;
            this.cartItemId = cartItemId;
            this.productId = productId;
            this.variantId = variantId;
            this.productName = productName;
            this.sku = sku;
            this.options = Map.copyOf(options);
            this.quantity = quantity;
            this.unitPrice = unitPrice;
            this.lineTotal = lineTotal;
        }
    }
}
