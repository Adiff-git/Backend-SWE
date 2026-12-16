package com.example.demo.checkout.payment.service.impl;

import com.example.demo.cart.service.CartCheckoutService;
import com.example.demo.checkout.converter.CheckoutConverter;
import com.example.demo.checkout.exception.VnpayAmountOutOfRangeException;
import com.example.demo.checkout.payment.PaymentJob;
import com.example.demo.checkout.payment.PaymentQuote;
import com.example.demo.checkout.payment.PaymentSessionView;
import com.example.demo.checkout.payment.VnpayClient;
import com.example.demo.checkout.payment.VnpayProperties;
import com.example.demo.checkout.payment.repository.PaymentSessionRepository;
import com.example.demo.checkout.payment.service.CheckoutPaymentService;
import com.example.demo.checkout.payment.service.PaymentJobService;
import com.example.demo.checkout.repository.CheckoutReceiptRepository;
import com.example.demo.inventory.dto.request.ReservationCommand;
import com.example.demo.inventory.dto.request.ReservationLine;
import com.example.demo.inventory.service.InventoryService;
import com.example.demo.order.dto.response.CreatedOrderSeed;
import com.example.demo.order.service.OrderCreationService;
import com.example.demo.points.service.PointWalletService;
import com.example.demo.voucher.dto.response.VoucherSnapshot;
import com.example.demo.voucher.service.VoucherService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class CheckoutPaymentServiceImpl implements CheckoutPaymentService {
    static final long MIN_CASH_VND = 5_000;
    static final long MAX_CASH_VND = 50_000_000;
    /** The browser address is not captured at admission yet; the sandbox accepts a fixed loopback address. */
    /** Used only when there is no HTTP request, such as a background retry. */
    static final String FALLBACK_IP_ADDRESS = "127.0.0.1";

    /**
     * The buyer's address as the container reports it. Behind a trusted proxy, enable
     * {@code server.forward-headers-strategy=native} so this is the forwarded client address, not the proxy's.
     */
    static String clientIp() {
        var attributes = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (attributes instanceof org.springframework.web.context.request.ServletRequestAttributes servlet) {
            String address = servlet.getRequest().getRemoteAddr();
            if (address != null && !address.isBlank() && address.length() <= 45) return address;
        }
        return FALLBACK_IP_ADDRESS;
    }
    private static final int RECEIPT_VERSION = 5;

    private final PaymentSessionRepository sessions;
    private final PaymentJobService jobs;
    private final PointWalletService wallet;
    private final VnpayClient client;
    private final VnpayProperties properties;
    private final Clock clock;
    private final CartCheckoutService carts;
    private final OrderCreationService orders;
    private final InventoryService inventory;
    private final VoucherService vouchers;
    private final CheckoutConverter converter;
    private final CheckoutReceiptRepository receipts;
    private final Duration expiry;
    private final Duration holdLimit;
    private final JsonMapper json = JsonMapper.builder().build();

    public CheckoutPaymentServiceImpl(PaymentSessionRepository sessions, PaymentJobService jobs, PointWalletService wallet,
            VnpayClient client, VnpayProperties properties, Clock clock, CartCheckoutService carts, OrderCreationService orders,
            InventoryService inventory, VoucherService vouchers, CheckoutConverter converter, CheckoutReceiptRepository receipts,
            @Value("${checkout.payment.expiry:PT15M}") Duration expiry,
            @Value("${checkout.payment.hold-limit:PT60M}") Duration holdLimit) {
        if (expiry.compareTo(Duration.ofSeconds(1)) < 0 || holdLimit.compareTo(expiry) < 0)
            throw new IllegalArgumentException("checkout.payment.expiry must be positive and not exceed the hold limit");
        this.sessions = sessions;
        this.jobs = jobs;
        this.wallet = wallet;
        this.client = client;
        this.properties = properties;
        this.clock = clock;
        this.carts = carts;
        this.orders = orders;
        this.inventory = inventory;
        this.vouchers = vouchers;
        this.converter = converter;
        this.receipts = receipts;
        this.expiry = expiry;
        this.holdLimit = holdLimit;
    }

    @Override @Transactional
    public PaymentSessionView admit(Admission a) {
        if (a.cashPayableVnd() < MIN_CASH_VND || a.cashPayableVnd() > MAX_CASH_VND) throw new VnpayAmountOutOfRangeException();
        Instant now = clock.instant();
        // The signed cutoff and the local deadline are the same whole-second instant.
        Instant quoteSecond = a.quotedAt().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = quoteSecond.plus(expiry);
        Instant holdUntil = quoteSecond.plus(holdLimit);
        String txnRef = "V" + UUID.randomUUID().toString().replace("-", "");
        String createDate = VnpayClient.format(quoteSecond);
        String expireDate = VnpayClient.format(expiresAt);
        String url = client.payUrl(new VnpayClient.PayInputs(txnRef, a.cashPayableVnd(), createDate, expireDate,
                "Thanh toan don hang " + txnRef, clientIp()));
        long id = sessions.insert(new PaymentSessionRepository.NewSession(a.checkoutRequestId(), a.owner(), a.quoteTotalVnd(),
                a.pointsUsedVnd(), a.cashPayableVnd(), a.quotedAt(), expiresAt, holdUntil, properties.tmnCode(), txnRef,
                createDate, expireDate, url, json.writeValueAsString(a.quote()), now));
        if (a.pointsUsedVnd() > 0) wallet.spendForSession(a.owner(), a.pointsUsedVnd(), id);
        // The entitlement is single-use, so only the first line carries it.
        boolean voucherAttached = false;
        for (var line : a.lines().stream().sorted(Comparator.comparing(l -> l.getId())).toList()) {
            Long voucher = !voucherAttached ? a.voucherEntitlementId() : null;
            voucherAttached = true;
            sessions.insertHold(id, line.getId(), line.getVariantId(), line.getQuantity(), voucher, now);
        }
        jobs.schedule(id, PaymentJob.Type.EXPIRY_CHECK, expiresAt);
        return replay(a.checkoutRequestId());
    }

    @Override @Transactional(readOnly = true)
    public PaymentSessionView replay(long checkoutRequestId) {
        return sessions.findByCheckoutRequest(checkoutRequestId).map(this::view)
                .orElseThrow(() -> new IllegalStateException("Checkout claim has no receipt or payment session"));
    }

    @Override @Transactional(readOnly = true)
    public Optional<PaymentSessionView> findOwned(long owner, long paymentId) {
        return sessions.findOwned(owner, paymentId).map(this::view);
    }

    @Override @Transactional(readOnly = true)
    public Optional<com.example.demo.checkout.dto.response.CheckoutReceiptResponse> receiptOf(long owner, long paymentId) {
        return sessions.findOwned(owner, paymentId).filter(s -> s.orderId() != null)
                .flatMap(s -> receipts.findByCustomerIdAndOperationAndIdempotencyKey(owner, "CHECKOUT", s.idempotencyKey()))
                .map(r -> converter.decode(r.getReceiptBody(), r.getReceiptVersion()));
    }

    private PaymentSessionView view(PaymentSessionRepository.Row row) {
        // The hosted URL is withdrawn at the deadline even when the worker has not moved the session on.
        boolean payable = "AWAITING_PAYMENT".equals(row.state()) && clock.instant().isBefore(row.expiresAt());
        return new PaymentSessionView(row.id(), row.state(), row.quoteTotalVnd(), row.pointsUsedVnd(), row.cashPayableVnd(),
                row.quotedAt(), row.expiresAt(), payable ? row.paymentUrl() : null, row.paidAt(),
                row.creditedAt(), row.orderId());
    }

    @Override @Transactional
    public Resolution resolve(long sessionId, boolean holdLimitReached) {
        var peek = sessions.findById(sessionId).orElseThrow(() -> new IllegalStateException("Unknown payment session"));
        carts.getCheckoutCartSeed(peek.userId()); // lock order: cart first, then the session
        var s = sessions.lock(sessionId).orElseThrow();
        if (s.state().equals("ORDER_CREATED") || s.state().equals("RECOVERY_CREDITED")) return Resolution.UNCHANGED;
        Instant now = clock.instant();
        var evidence = sessions.evidence(sessionId);
        var captured = evidence.stream().filter(e -> e.outcome().equals("CAPTURED")).findFirst().orElse(null);
        boolean live = s.state().equals("AWAITING_PAYMENT") || s.state().equals("RECONCILING");
        boolean holdsActive = sessions.holds(sessionId).stream().allMatch(h -> h.state().equals("ACTIVE"));
        if (captured != null) {
            if (captured.transactionNo() != null) sessions.recordTransactionNo(sessionId, captured.transactionNo());
            Instant paidAt = captured.payDate();
            if (paidAt != null) {
                if (live && holdsActive && paidAt.isBefore(s.expiresAt())) return finalizeOrder(s, paidAt, now);
                return recoveryCredit(s, paidAt, now);
            }
            // Capture verified but its time is unknown: wait while the holds are valid, otherwise credit it.
            if (holdLimitReached || !live || !holdsActive) return recoveryCredit(s, null, now);
            return reconciling(s, now);
        }
        boolean noCapture = evidence.stream().anyMatch(e -> e.outcome().equals("NO_CAPTURE"));
        boolean pastDeadline = !now.isBefore(s.expiresAt());
        if (live && noCapture && pastDeadline) {
            boolean expired = evidence.stream().anyMatch(e -> e.outcome().equals("NO_CAPTURE") && "15".equals(e.responseCode()));
            return release(s, expired ? "EXPIRED" : "FAILED", "NONE", now);
        }
        if (live && holdLimitReached) return release(s, "PAYMENT_REVIEW", "OPEN", now);
        if (live && pastDeadline) return reconciling(s, now);
        return Resolution.UNCHANGED;
    }

    private Resolution reconciling(PaymentSessionRepository.Row s, Instant now) {
        if (s.state().equals("RECONCILING")) return Resolution.UNCHANGED;
        if (!s.state().equals("AWAITING_PAYMENT")) return Resolution.UNCHANGED;
        sessions.transition(s.id(), "RECONCILING", now);
        return Resolution.RECONCILING;
    }

    private Resolution release(PaymentSessionRepository.Row s, String state, String review, Instant now) {
        sessions.resolveHolds(s.id(), "RELEASED", now);
        if (s.pointsUsedVnd() > 0 && !s.pointsReleased()) wallet.releaseHold(s.userId(), s.pointsUsedVnd(), s.id());
        sessions.released(s.id(), state, review, now);
        return Resolution.valueOf(state);
    }

    /** The captured cash becomes points. Held points come back first. Never creates an order. */
    private Resolution recoveryCredit(PaymentSessionRepository.Row s, Instant paidAt, Instant now) {
        sessions.resolveHolds(s.id(), "RELEASED", now);
        if (s.pointsUsedVnd() > 0 && !s.pointsReleased()) wallet.releaseHold(s.userId(), s.pointsUsedVnd(), s.id());
        wallet.creditPayment(s.userId(), s.cashPayableVnd(), s.id());
        sessions.credited(s.id(), paidAt, now);
        return Resolution.RECOVERY_CREDITED;
    }

    private Resolution finalizeOrder(PaymentSessionRepository.Row s, Instant paidAt, Instant now) {
        PaymentQuote quote = json.readValue(s.quoteJson(), PaymentQuote.class);
        Instant placedAt = now.truncatedTo(ChronoUnit.MICROS);
        long owner = s.userId();
        // Converted holds no longer count against stock or voucher capacity, so the order can take them.
        sessions.resolveHolds(s.id(), "CONVERTED", now);
        VoucherSnapshot quoted = quote.voucherSnapshot() == null ? null : json.readValue(quote.voucherSnapshot(), VoucherSnapshot.class);
        var voucher = quote.voucherQuote(owner, quoted, placedAt);
        CreatedOrderSeed created = orders.createOrder(quote.toCommand(owner, placedAt, s.pointsUsedVnd(),
                voucher == null ? null : voucher.getSnapshot()));
        inventory.reserveReservations(new ReservationCommand(created.getId(), placedAt, created.getItems().stream()
                .map(item -> new ReservationLine(item.getId(), item.getSnapshot().getVariantId(), item.getSnapshot().getQuantity())).toList()));
        if (voucher != null) vouchers.redeemVoucher(voucher, created.getId());
        // Purchased lines go, unless the buyer changed them since the quote. A different voucher selection stays.
        Map<Long, Integer> bought = new LinkedHashMap<>();
        quote.items().forEach(i -> bought.put(i.cartItemId(), i.quantity()));
        carts.consumeBoughtItems(owner, bought);
        if (quoted != null) carts.clearVoucherIfSelected(owner, quoted.getWalletEntitlementId());
        var response = converter.toReceipt(created, List.of());
        String body = converter.encode(response);
        converter.decode(body, RECEIPT_VERSION);
        receipts.insertSuccess(owner, s.idempotencyKey(), quote.addressId(), s.fingerprint(), created.getId(), RECEIPT_VERSION,
                "/api/me/orders/" + created.getId(), body, placedAt);
        sessions.orderCreated(s.id(), created.getId(), paidAt, now);
        return Resolution.ORDER_CREATED;
    }
}
