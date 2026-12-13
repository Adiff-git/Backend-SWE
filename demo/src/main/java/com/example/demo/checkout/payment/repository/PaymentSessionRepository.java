package com.example.demo.checkout.payment.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Persistence for VNPAY payment sessions, holds and evidence. Callers hold the locks documented in the data model. */
@Repository
@RequiredArgsConstructor
public class PaymentSessionRepository {
    private static final String COLUMNS = "s.id,s.checkout_request_id,s.user_id,s.state,s.quote_total_vnd,s.points_used_vnd,"
            + "s.cash_payable_vnd,s.quoted_at,s.expires_at,s.hold_until,s.paid_at,s.credited_at,s.order_id,s.txn_ref,s.payment_url,"
            + "s.pay_create_date,s.points_released,s.review_state,s.quote::TEXT AS quote,r.idempotency_key,r.request_fingerprint ";
    private static final String FROM = "FROM checkout_payment_sessions s JOIN checkout_requests r ON r.id=s.checkout_request_id ";
    private final JdbcClient jdbc;

    public record NewSession(long checkoutRequestId, long userId, long quoteTotalVnd, long pointsUsedVnd, long cashPayableVnd,
            Instant quotedAt, Instant expiresAt, Instant holdUntil, String terminalCode, String txnRef,
            String payCreateDate, String payExpireDate, String paymentUrl, String quoteJson, Instant now) {}

    public record Row(long id, long checkoutRequestId, long userId, String state, long quoteTotalVnd, long pointsUsedVnd,
            long cashPayableVnd, Instant quotedAt, Instant expiresAt, Instant holdUntil, Instant paidAt, Instant creditedAt,
            Long orderId, String txnRef, String paymentUrl, String payCreateDate, boolean pointsReleased, String reviewState,
            String quoteJson, String idempotencyKey, String fingerprint) {}

    public record Hold(long cartItemId, UUID variantId, int quantity, Long voucherEntitlementId, String state) {}

    public record Evidence(long id, String source, String outcome, String responseCode, Instant payDate, String transactionNo, Long wireAmount, Instant receivedAt) {}

    public long insert(NewSession s) {
        return jdbc.sql("""
                INSERT INTO checkout_payment_sessions(checkout_request_id,user_id,quote_total_vnd,points_used_vnd,cash_payable_vnd,
                    quoted_at,expires_at,hold_until,terminal_code,txn_ref,wire_amount,pay_create_date,pay_expire_date,payment_url,quote,
                    created_at,updated_at)
                VALUES (:request,:user,:total,:points,:cash,:quoted,:expires,:hold,:terminal,:ref,:wire,:created,:expire,:url,
                    CAST(:quote AS JSONB),:now,:now)
                RETURNING id""")
                .param("request", s.checkoutRequestId()).param("user", s.userId()).param("total", s.quoteTotalVnd())
                .param("points", s.pointsUsedVnd()).param("cash", s.cashPayableVnd())
                .param("quoted", Timestamp.from(s.quotedAt())).param("expires", Timestamp.from(s.expiresAt()))
                .param("hold", Timestamp.from(s.holdUntil())).param("terminal", s.terminalCode()).param("ref", s.txnRef())
                .param("wire", java.math.BigInteger.valueOf(s.cashPayableVnd()).multiply(java.math.BigInteger.valueOf(100)))
                .param("created", s.payCreateDate()).param("expire", s.payExpireDate()).param("url", s.paymentUrl())
                .param("quote", s.quoteJson()).param("now", Timestamp.from(s.now())).query(Long.class).single();
    }

    public void insertHold(long sessionId, long cartItemId, UUID variantId, int quantity, Long voucherEntitlementId, Instant now) {
        jdbc.sql("INSERT INTO checkout_holds(session_id,cart_item_id,product_variant_id,quantity,voucher_entitlement_id,created_at) "
                + "VALUES (:session,:item,:variant,:quantity,:voucher,:now)")
                .param("session", sessionId).param("item", cartItemId).param("variant", variantId).param("quantity", quantity)
                .param("voucher", voucherEntitlementId).param("now", Timestamp.from(now)).update();
    }

    public Optional<Row> findByCheckoutRequest(long checkoutRequestId) { return one("WHERE s.checkout_request_id=:id", checkoutRequestId); }

    public Optional<Row> findById(long id) { return one("WHERE s.id=:id", id); }

    /** Locks the session row. The cart lock, when needed, was taken before this. */
    public Optional<Row> lock(long id) { return one("WHERE s.id=:id FOR UPDATE OF s", id); }

    public Optional<Row> findOwned(long owner, long id) {
        return findById(id).filter(row -> row.userId() == owner);
    }

    public Optional<Row> findByTxnRef(String txnRef) {
        return jdbc.sql("SELECT " + COLUMNS + FROM + "WHERE s.txn_ref=:id").param("id", txnRef).query(this::map).optional();
    }

    private Optional<Row> one(String where, Object id) {
        return jdbc.sql("SELECT " + COLUMNS + FROM + where).param("id", id).query(this::map).optional();
    }

    private Row map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Row(rs.getLong("id"), rs.getLong("checkout_request_id"), rs.getLong("user_id"), rs.getString("state"),
                rs.getBigDecimal("quote_total_vnd").longValueExact(), rs.getLong("points_used_vnd"),
                rs.getBigDecimal("cash_payable_vnd").longValueExact(), rs.getTimestamp("quoted_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(), rs.getTimestamp("hold_until").toInstant(),
                instant(rs.getTimestamp("paid_at")), instant(rs.getTimestamp("credited_at")), (Long) rs.getObject("order_id"),
                rs.getString("txn_ref"), rs.getString("payment_url"), rs.getString("pay_create_date"), rs.getBoolean("points_released"),
                rs.getString("review_state"), rs.getString("quote"), rs.getString("idempotency_key"), rs.getString("request_fingerprint"));
    }

    public List<Hold> holds(long sessionId) {
        return jdbc.sql("SELECT cart_item_id,product_variant_id,quantity,voucher_entitlement_id,state FROM checkout_holds "
                + "WHERE session_id=:id ORDER BY cart_item_id").param("id", sessionId)
                .query((rs, n) -> new Hold(rs.getLong("cart_item_id"), rs.getObject("product_variant_id", UUID.class),
                        rs.getInt("quantity"), (Long) rs.getObject("voucher_entitlement_id"), rs.getString("state"))).list();
    }

    /** Moves every active hold of the session to {@code state}. Returns how many changed. */
    public int resolveHolds(long sessionId, String state, Instant now) {
        return jdbc.sql("UPDATE checkout_holds SET state=:state, resolved_at=:now WHERE session_id=:id AND state='ACTIVE'")
                .param("state", state).param("now", Timestamp.from(now)).param("id", sessionId).update();
    }

    public void orderCreated(long id, long orderId, Instant paidAt, Instant now) {
        update("UPDATE checkout_payment_sessions SET state='ORDER_CREATED', order_id=:order, paid_at=:paid, holds_resolved_at=:now, "
                + "updated_at=:now WHERE id=:id", id, now, "order", orderId, "paid", Timestamp.from(paidAt));
        // The order's payment record was created PAID at placement; point it at the session and the provider's capture time.
        jdbc.sql("UPDATE order_payments SET payment_session_id=:id, paid_at=:paid WHERE order_id=:order AND status='PAID'")
                .param("id", id).param("order", orderId).param("paid", Timestamp.from(paidAt)).update();
    }

    public void transition(long id, String state, Instant now) {
        update("UPDATE checkout_payment_sessions SET state=:state, updated_at=:now WHERE id=:id", id, now, "state", state);
    }

    /** Records that holds were released at {@code now} and the session now has {@code state}. */
    public void released(long id, String state, String review, Instant now) {
        update("UPDATE checkout_payment_sessions SET state=:state, review_state=:review, "
                + "holds_resolved_at=COALESCE(holds_resolved_at,:now), points_released=TRUE, updated_at=:now WHERE id=:id",
                id, now, "state", state, "review", review);
    }

    public void credited(long id, Instant paidAt, Instant now) {
        update("UPDATE checkout_payment_sessions SET state='RECOVERY_CREDITED', review_state=CASE WHEN review_state='OPEN' THEN 'RESOLVED' ELSE review_state END, "
                + "paid_at=COALESCE(:paid,paid_at), credited_at=:now, holds_resolved_at=COALESCE(holds_resolved_at,:now), "
                + "points_released=TRUE, updated_at=:now WHERE id=:id", id, now, "paid", paidAt == null ? null : Timestamp.from(paidAt));
    }

    private void update(String sql, long id, Instant now, Object... params) {
        var spec = jdbc.sql(sql).param("id", id).param("now", Timestamp.from(now));
        for (int i = 0; i < params.length; i += 2) spec = spec.param((String) params[i], params[i + 1]);
        if (spec.update() != 1) throw new IllegalStateException("Payment session " + id + " was not updated");
    }

    /** Stores one observation. Empty when the same observation was already recorded. */
    public Optional<Long> insertEvidence(Long sessionId, String txnRef, String source, String dedupeKey, String responseCode,
            String transactionStatus, String transactionNo, Long wireAmount, String outcome, Instant payDate, String requestId,
            String responseId, String payloadJson, Instant now) {
        return jdbc.sql("INSERT INTO checkout_payment_evidence(session_id,txn_ref,source,dedupe_key,response_code,transaction_status,"
                + "provider_transaction_no,wire_amount,outcome,pay_date,request_id,provider_response_id,payload,received_at) "
                + "VALUES (:session,:ref,:source,:dedupe,:rc,:ts,:tn,:amount,:outcome,:pay,:req,:resp,CAST(:payload AS JSONB),:now) "
                + "ON CONFLICT (dedupe_key) DO NOTHING RETURNING id")
                .param("session", sessionId).param("ref", txnRef).param("source", source).param("dedupe", dedupeKey)
                .param("rc", responseCode).param("ts", transactionStatus).param("tn", transactionNo).param("amount", wireAmount)
                .param("outcome", outcome).param("pay", payDate == null ? null : Timestamp.from(payDate)).param("req", requestId)
                .param("resp", responseId).param("payload", payloadJson).param("now", Timestamp.from(now)).query(Long.class).optional();
    }

    public void acknowledge(long evidenceId, String ackCode) {
        jdbc.sql("UPDATE checkout_payment_evidence SET ack_code=:ack WHERE id=:id").param("ack", ackCode).param("id", evidenceId).update();
    }

    public List<Evidence> evidence(long sessionId) {
        return jdbc.sql("SELECT id,source,outcome,response_code,pay_date,provider_transaction_no,wire_amount,received_at FROM checkout_payment_evidence "
                + "WHERE session_id=:id ORDER BY id").param("id", sessionId)
                .query((rs, n) -> new Evidence(rs.getLong("id"), rs.getString("source"), rs.getString("outcome"), rs.getString("response_code"),
                        instant(rs.getTimestamp("pay_date")), rs.getString("provider_transaction_no"),
                        rs.getBigDecimal("wire_amount") == null ? null : rs.getBigDecimal("wire_amount").longValueExact(),
                        rs.getTimestamp("received_at").toInstant())).list();
    }

    /** Records the provider payment number once; it is unique per terminal. */
    public void recordTransactionNo(long id, String transactionNo) {
        jdbc.sql("UPDATE checkout_payment_sessions SET provider_transaction_no=COALESCE(provider_transaction_no,:no) WHERE id=:id")
                .param("no", transactionNo).param("id", id).update();
    }

    private static Instant instant(Timestamp t) { return t == null ? null : t.toInstant(); }
}
