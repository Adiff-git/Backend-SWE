package com.example.demo.checkout.service.impl;

import com.example.demo.cart.dto.response.CheckoutCartSeed;
import com.example.demo.cart.service.CartCheckoutService;
import com.example.demo.catalog.dto.response.CheckoutVariantState;
import com.example.demo.catalog.service.CatalogCheckoutService;
import com.example.demo.checkout.calculator.CheckoutCalculator;
import com.example.demo.checkout.converter.CheckoutConverter;
import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.dto.response.CheckoutCalculation;
import com.example.demo.checkout.dto.response.CheckoutOutcome;
import com.example.demo.checkout.dto.response.CheckoutReceiptResponse;
import com.example.demo.checkout.dto.response.SkippedCheckoutItem;
import com.example.demo.checkout.entity.CheckoutReceipt;
import com.example.demo.checkout.exception.CheckoutInProgressException;
import com.example.demo.checkout.exception.InvalidCheckoutRequestException;
import com.example.demo.checkout.payment.PaymentMethodCatalog;
import com.example.demo.checkout.exception.NoEligibleCheckoutItemsException;
import com.example.demo.checkout.repository.CheckoutReceiptRepository;
import com.example.demo.checkout.repository.CheckoutRequestRepository;
import com.example.demo.checkout.payment.service.CheckoutPaymentService;
import com.example.demo.checkout.service.CheckoutService;
import com.example.demo.checkout.exception.CheckoutCartHeldException;
import com.example.demo.checkout.validator.CheckoutValidator;
import com.example.demo.common.identity.IdentityUnavailableException;
import com.example.demo.order.dto.request.CreateOrderCommand;
import com.example.demo.order.dto.response.CreatedOrderSeed;
import com.example.demo.order.service.OrderCreationService;
import com.example.demo.user.dto.response.CheckoutAddressSnapshot;
import com.example.demo.user.exception.ResourceNotFoundException;
import com.example.demo.user.service.AddressService;
import com.example.demo.user.service.UserService;
import jakarta.annotation.PostConstruct;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CheckoutServiceImpl implements CheckoutService {
    private static final String OPERATION = "CHECKOUT";
    private final CheckoutReceiptRepository receipts;
    private final CheckoutRequestRepository requests;
    private final CheckoutPaymentService payments;
    private final UserService users;
    private final AddressService addresses;
    private final CartCheckoutService carts;
    private final CatalogCheckoutService catalog;
    private final OrderCreationService orders;
    private final com.example.demo.inventory.service.InventoryService inventory;
    private final CheckoutValidator validator;
    private static java.util.Map<java.util.UUID,java.math.BigInteger> productTotals(CheckoutCalculation calculation) {
        java.util.Map<java.util.UUID,java.math.BigInteger> totals = new java.util.HashMap<>();
        calculation.getLines().forEach(line -> totals.merge(line.getState().getProductId(), line.getLineTotal(), BigInteger::add));
        return totals;
    }
    private final CheckoutCalculator calculator;
    private final CheckoutConverter converter;
    private final Clock clock;
    private final com.example.demo.voucher.service.VoucherService vouchers;
    private final PaymentMethodCatalog paymentMethods;
    private final tools.jackson.databind.json.JsonMapper snapshotJson = tools.jackson.databind.json.JsonMapper.builder().build();
    private final com.example.demo.checkout.payment.VnpayClient vnpay;
    private final com.example.demo.points.service.PointWalletService wallet;
    private final com.example.demo.store.service.StoreSettingsService storeSettings;
    @Value("${checkout.lock-timeout-ms:5000}") private long lockTimeoutMs = 5000;

    @PostConstruct void validateConfiguration() {
        if (lockTimeoutMs <= 0) throw new IllegalArgumentException("Checkout lock timeout must be positive");
    }

    /** The COD-only form. It needs its own transaction because the interface default would bypass the proxy. */
    @Override
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public CheckoutReceiptResponse checkout(Long owner, String key, CheckoutRequest request) {
        return CheckoutService.super.checkout(owner, key, request);
    }

    @Override
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public CheckoutOutcome place(Long owner, String key, CheckoutRequest request) {
        validator.request(owner,key,request);
        CheckoutOutcome replayed = resolveExisting(owner,key,request);
        if (replayed != null) return replayed;
        boolean acquired = receipts.tryFence(validator.fenceKey(owner,key));
        replayed = resolveExisting(owner,key,request); // New READ_COMMITTED statement on both acquired and busy branches.
        if (replayed != null) return replayed;
        if (!acquired) throw new CheckoutInProgressException();

        try {
            if (users.getUserEntityForUpdate(owner).getAccountStatus() != com.example.demo.user.enums.AccountStatus.ACTIVE) {
                throw new IdentityUnavailableException();
            }
        }
        catch (ResourceNotFoundException unavailable) { throw new IdentityUnavailableException(); }
        receipts.setLockTimeout(lockTimeoutMs + "ms"); // User service installs its own timeout; reapply ours.
        CheckoutAddressSnapshot address = addresses.getCheckoutAddressSnapshot(owner,request.getAddressId());
        if (!paymentMethods.lockActive(request.getPaymentMethodId())) throw new InvalidCheckoutRequestException();
        CheckoutCartSeed seed = carts.getCheckoutCartSeed(owner);
        var catalogView = catalog.getCheckoutCatalogView(seed.getRows().stream().map(CheckoutCartSeed.Row::getVariantId).toList());
        Map<UUID, CheckoutVariantState> states = catalogView.getStates();
        Instant at = catalogView.getPricingInstant();
        List<CheckoutCartSeed.Row> included = new ArrayList<>();
        List<SkippedCheckoutItem> skipped = new ArrayList<>();
        for (CheckoutCartSeed.Row row : seed.getRows()) {
            SkippedCheckoutItem.Reason reason = validator.reason(row,states.get(row.getVariantId()));
            if (reason == null) included.add(row);
            else skipped.add(new SkippedCheckoutItem(row.getId(),reason));
        }
        // A line held by another payment session rejects the whole attempt, before any stock-based skip.
        if (carts.anyLineHeld(included.stream().map(CheckoutCartSeed.Row::getId).toList())) throw new CheckoutCartHeldException();
        Map<UUID, com.example.demo.inventory.dto.response.InventoryAvailability> availability = inventory.lockAvailability(
                included.stream().map(CheckoutCartSeed.Row::getVariantId).toList());
        java.util.Set<UUID> uniqueVariants = new java.util.HashSet<>();
        java.util.Iterator<CheckoutCartSeed.Row> candidates = included.iterator();
        while (candidates.hasNext()) {
            CheckoutCartSeed.Row row = candidates.next();
            if (!uniqueVariants.add(row.getVariantId())) throw new com.example.demo.inventory.exception.InventoryConflictException();
            SkippedCheckoutItem.Reason reason = validator.stockReason(row, availability.get(row.getVariantId()));
            if (reason != null) {
                skipped.add(new SkippedCheckoutItem(row.getId(), reason));
                candidates.remove();
            }
        }
        skipped.sort(Comparator.comparing(SkippedCheckoutItem::getCartItemId));
        if (included.isEmpty()) throw new NoEligibleCheckoutItemsException(skipped);
        CheckoutCalculation calculation = calculator.calculate(included,states);
        com.example.demo.voucher.dto.response.CheckoutVoucherQuote voucher = seed.getSelectedEntitlementId()==null
                ? new com.example.demo.voucher.dto.response.CheckoutVoucherQuote(owner,null,calculation.getTotal(),at,null)
                : vouchers.lockCheckoutVoucher(owner,seed.getSelectedEntitlementId(),calculation.getTotal(),productTotals(calculation),at);
        List<CreateOrderCommand.Item> items = calculation.getLines().stream().map(line -> new CreateOrderCommand.Item(
                line.getRow().getId(),line.getState().getProductId(),line.getState().getVariantId(),line.getState().getProductName(),
                line.getState().getSku(),line.getState().getOptions(),line.getRow().getQuantity(),line.getUnitPrice(),line.getLineTotal(),line.getState().getPricing())).toList();
        BigInteger shippingFee = BigInteger.valueOf(storeSettings.getCurrentShippingFee());
        BigInteger payable = calculation.getTotal().subtract(voucher.getDiscount()).add(shippingFee);
        calculator.validateAmount(payable);
        long points = validator.points(request, payable);
        // Claim the key before branching on the payment method. The claim commits or rolls back with the result.
        boolean online = paymentMethods.isVnpay(request.getPaymentMethodId());
        if (online && !vnpay.enabled()) throw new InvalidCheckoutRequestException();
        int version = online ? 6 : points > 0 ? 5 : 4;
        CreateOrderCommand orderCommand = new CreateOrderCommand(owner, at, address.getRecipientName(),
                address.getRecipientPhone(), address.getDeliveryAddress(), items, calculation.getTotal(),
                voucher.getDiscount(), payable, voucher.getSnapshot(), shippingFee, request.getPaymentMethodId(), request.getNote(), points);
        long claim = requests.claim(owner,key,version,validator.fingerprint(request),request.getPaymentMethodId(),points,at)
                .orElseThrow(CheckoutInProgressException::new);
        if (online) {
            return CheckoutOutcome.ofSession(payments.admit(new CheckoutPaymentService.Admission(owner,claim,at,
                    payable.longValueExact(),points,payable.longValueExact()-points,included,
                    voucher.getSnapshot()==null ? null : voucher.getSnapshot().getWalletEntitlementId(),
                    com.example.demo.checkout.payment.PaymentQuote.of(request.getAddressId(), orderCommand, voucher.getSnapshot()==null ? null : voucher,
                            voucher.getSnapshot()==null ? null : snapshotJson.writeValueAsString(voucher.getSnapshot()),
                            included.stream().map(CheckoutCartSeed.Row::getId).toList()))));
        }
        CreatedOrderSeed created = orders.createOrder(orderCommand);
        // The user row is already locked by this transaction (identity check), so spending cannot overdraw.
        if (points > 0) wallet.spendForOrder(owner, points, created.getId());
        inventory.reserveReservations(new com.example.demo.inventory.dto.request.ReservationCommand(created.getId(), at,
                created.getItems().stream().map(item -> new com.example.demo.inventory.dto.request.ReservationLine(
                        item.getId(), item.getSnapshot().getVariantId(), item.getSnapshot().getQuantity())).toList()));
        if (voucher.getSnapshot()!=null) vouchers.redeemVoucher(voucher,created.getId());
        carts.consumeCheckoutItems(owner,seed,included);
        if (voucher.getSnapshot()!=null) carts.clearCheckoutVoucher(owner,seed);
        CheckoutReceiptResponse response = converter.toReceipt(created,skipped);
        String body = converter.encode(response);
        converter.decode(body,points > 0 ? 5 : 4); // Prove durable representation is decodable before committing any outcome.
        receipts.insertSuccess(owner,key,request.getAddressId(),validator.fingerprint(request),
                created.getId(),points > 0 ? 5 : 4,"/api/me/orders/"+created.getId(),body,at);
        requests.attachReceipt(claim,owner,key);
        return CheckoutOutcome.ofReceipt(response);
    }

    /** The committed result for this key, if any: a receipt, or a claim that must match the request. */
    private CheckoutOutcome resolveExisting(Long owner, String key, CheckoutRequest request) {
        var claim = requests.find(owner,key).orElse(null);
        // A claim without a receipt belongs to a payment session, even after that session created an order and receipt.
        if (claim != null && claim.receiptId() == null) {
            validator.matching(claim,request);
            return CheckoutOutcome.ofSession(payments.replay(claim.id()));
        }
        CheckoutReceipt receipt = lookup(owner,key);
        if (receipt != null) return CheckoutOutcome.ofReceipt(replay(receipt,request));
        if (claim == null) return null;
        validator.matching(claim,request);
        throw new IllegalStateException("Checkout claim has no result");
    }

    private CheckoutReceipt lookup(Long owner, String key) {
        return receipts.findByCustomerIdAndOperationAndIdempotencyKey(owner,OPERATION,key).orElse(null);
    }

    private CheckoutReceiptResponse replay(CheckoutReceipt receipt, CheckoutRequest request) {
        validator.matching(receipt,request);
        return converter.decode(receipt.getReceiptBody(),receipt.getReceiptVersion());
    }
}
