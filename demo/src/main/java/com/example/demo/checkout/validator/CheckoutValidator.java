package com.example.demo.checkout.validator;

import com.example.demo.cart.dto.response.CheckoutCartSeed;
import com.example.demo.catalog.dto.response.CheckoutVariantState;
import com.example.demo.catalog.entity.ProductStatus;
import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.dto.response.SkippedCheckoutItem;
import com.example.demo.checkout.entity.CheckoutReceipt;
import com.example.demo.checkout.payment.PaymentMethodCatalog;
import com.example.demo.checkout.exception.CheckoutKeyConflictException;
import com.example.demo.checkout.exception.InvalidCheckoutRequestException;
import com.example.demo.common.identity.IdentityUnavailableException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.stereotype.Component;

@Component
public class CheckoutValidator {
    public SkippedCheckoutItem.Reason stockReason(CheckoutCartSeed.Row row,
            com.example.demo.inventory.dto.response.InventoryAvailability availability) {
        if (availability == null || "INVENTORY_UNAVAILABLE".equals(availability.getStatus())) return SkippedCheckoutItem.Reason.INVENTORY_UNAVAILABLE;
        return availability.getAvailableQuantity() < row.getQuantity() ? SkippedCheckoutItem.Reason.INSUFFICIENT_STOCK : null;
    }
    public void request(Long owner, String key, CheckoutRequest request) {
        if (owner == null || owner <= 0) throw new IdentityUnavailableException();
        if (key == null || !key.matches("[A-Za-z0-9_-]{16,128}") || request == null
                || request.getAddressId() == null || request.getAddressId() <= 0
                || request.getPaymentMethodId() == null || request.getPaymentMethodId() <= 0
                || !request.hasValidNote()) throw new InvalidCheckoutRequestException();
    }

    public void matching(CheckoutReceipt receipt, CheckoutRequest request) {
        int version = receipt.getReceiptVersion();
        if (version < 1 || version > 5 || receipt.getResponseStatus() != 201)
            throw new IllegalStateException("Unsupported stored checkout receipt");
        if (!request.getAddressId().equals(receipt.getRequestAddressId())) throw new CheckoutKeyConflictException();
        if (version < 4) {
            if (request.getPaymentMethodId() != PaymentMethodCatalog.COD_ID || request.getNote() != null || pointsRequested(request) != 0
                    || !fingerprint(request.getAddressId()).equals(receipt.getRequestFingerprint()))
                throw new CheckoutKeyConflictException();
        } else if (!fingerprint(request).equals(receipt.getRequestFingerprint())) {
            throw new CheckoutKeyConflictException();
        }
    }

    /** A registry claim without a receipt must have been made for exactly this request. */
    public void matching(com.example.demo.checkout.repository.CheckoutRequestRepository.Claim claim, CheckoutRequest request) {
        if (claim.fingerprintVersion() < 4 || !fingerprint(request).equals(claim.fingerprint())
                || claim.paymentMethodId() != request.getPaymentMethodId()) throw new CheckoutKeyConflictException();
    }

    /** The requested points normalized to a plain value: omitted, null and zero all mean none. */
    private static java.math.BigDecimal normalizedPoints(CheckoutRequest request) {
        java.math.BigDecimal value = request.getPointsToUse();
        return value == null || value.signum() == 0 ? java.math.BigDecimal.ZERO : value.stripTrailingZeros();
    }

    private static int pointsRequested(CheckoutRequest request) { return normalizedPoints(request).signum() == 0 ? 0 : 1; }

    /**
     * Points to pay with, within the payable total. Negative, fractional or too-large values are {@code POINTS_INVALID}.
     * Whether the buyer has that many is checked by the wallet in the same transaction.
     */
    public long points(CheckoutRequest request, java.math.BigInteger payable) {
        java.math.BigDecimal value = normalizedPoints(request);
        if (value.signum() < 0 || value.scale() > 0 || value.toBigInteger().compareTo(payable) > 0)
            throw new com.example.demo.points.exception.PointsInvalidException();
        return value.longValueExact();
    }

    public long fenceKey(Long owner, String key) { return ByteBuffer.wrap(digest("checkout:v1:"+owner+":"+key)).getLong(); }
    public String fingerprint(Long address) { return HexFormat.of().formatHex(digest("checkout:v1:addressId="+address)); }

    public String fingerprint(CheckoutRequest request) {
        String base = "checkout:v2:" + request.getAddressId() + ":" + request.getPaymentMethodId()
                + (request.getNote() == null ? ":null" : ":text:" + request.getNote());
        // Without points the fingerprint is the one stored before points existed.
        String points = normalizedPoints(request).signum() == 0 ? "" : ":points:" + normalizedPoints(request).toPlainString();
        return HexFormat.of().formatHex(digest(points.isEmpty() ? base : base.replace("checkout:v2:", "checkout:v3:") + points));
    }

    private byte[] digest(String value) {
        try { return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    public SkippedCheckoutItem.Reason reason(CheckoutCartSeed.Row row, CheckoutVariantState state) {
        if (state == null || !state.isEnabled()) return SkippedCheckoutItem.Reason.VARIANT_UNAVAILABLE;
        if (state.getProductId() == null || state.getStatus() == null) return SkippedCheckoutItem.Reason.PRODUCT_UNAVAILABLE;
        if (state.getStatus() != ProductStatus.PUBLISHED) return SkippedCheckoutItem.Reason.PRODUCT_NOT_FOR_SALE;
        if (row.getQuantity() < 1 || row.getQuantity() > 999) return SkippedCheckoutItem.Reason.INVALID_QUANTITY;
        if (state.getPrice() == null || state.getPrice().signum() < 0) return SkippedCheckoutItem.Reason.INVALID_PRICE;
        try { state.getPrice().toBigIntegerExact(); }
        catch (ArithmeticException invalid) { return SkippedCheckoutItem.Reason.INVALID_PRICE; }
        return null;
    }
}
