-- One payment record per order. The cash portion is what the buyer owes in money; points are tracked on the order.
-- COD is UNPAID until an admin completes the order (the cash is collected on delivery). VNPAY is PAID from the start.
-- An order paid entirely with points is PAID at placement. A cancelled order voids an unpaid record and refunds a paid one.
CREATE TABLE order_payments (
    order_id BIGINT PRIMARY KEY,
    method_code TEXT NOT NULL,
    status TEXT NOT NULL,
    amount_vnd NUMERIC NOT NULL,
    points_used_vnd BIGINT NOT NULL DEFAULT 0,
    paid_at TIMESTAMPTZ,
    refunded_at TIMESTAMPTZ,
    confirmed_by BIGINT,
    payment_session_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_order_payments_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT fk_order_payments_confirmed_by FOREIGN KEY (confirmed_by) REFERENCES users (id),
    CONSTRAINT fk_order_payments_session FOREIGN KEY (payment_session_id) REFERENCES checkout_payment_sessions (id),
    CONSTRAINT uk_order_payments_session UNIQUE (payment_session_id),
    CONSTRAINT ck_order_payments_status CHECK (status IN ('UNPAID', 'PAID', 'VOID', 'REFUNDED')),
    CONSTRAINT ck_order_payments_amounts CHECK (amount_vnd >= 0 AND TRUNC(amount_vnd) = amount_vnd AND points_used_vnd >= 0),
    CONSTRAINT ck_order_payments_paid CHECK ((status IN ('PAID', 'REFUNDED')) = (paid_at IS NOT NULL)),
    CONSTRAINT ck_order_payments_refunded CHECK ((status = 'REFUNDED') = (refunded_at IS NOT NULL))
);
CREATE INDEX ix_order_payments_status ON order_payments (status);

-- The paid/unpaid outcome of an order that already has this status. Shared by new rows and the backfill.
CREATE FUNCTION order_payment_status(cash NUMERIC, method TEXT, order_status TEXT) RETURNS TEXT
LANGUAGE SQL IMMUTABLE AS $$
    SELECT CASE
        WHEN order_status = 'CANCELLED' THEN CASE WHEN cash = 0 OR method = 'VNPAY' THEN 'REFUNDED' ELSE 'VOID' END
        WHEN cash = 0 OR method = 'VNPAY' OR order_status = 'COMPLETED' THEN 'PAID'
        ELSE 'UNPAID' END
$$;

-- Backfill. COD collected by an admin keeps that admin when the transition was recorded.
INSERT INTO order_payments (order_id, method_code, status, amount_vnd, points_used_vnd, paid_at, refunded_at, confirmed_by, payment_session_id, created_at)
SELECT o.id, COALESCE(pm.code, 'COD'), order_payment_status(o.cash_payable_vnd, COALESCE(pm.code, 'COD'), o.status),
       o.cash_payable_vnd, o.points_used_vnd,
       CASE WHEN order_payment_status(o.cash_payable_vnd, COALESCE(pm.code, 'COD'), o.status) IN ('PAID', 'REFUNDED')
            THEN COALESCE(s.paid_at, o.completed_at, o.placed_at) END,
       CASE WHEN order_payment_status(o.cash_payable_vnd, COALESCE(pm.code, 'COD'), o.status) = 'REFUNDED' THEN o.cancelled_at END,
       CASE WHEN o.status = 'COMPLETED' AND o.cash_payable_vnd > 0 AND COALESCE(pm.code, 'COD') = 'COD' THEN t.actor_user_id END,
       s.id, o.placed_at
FROM orders o
LEFT JOIN payment_methods pm ON pm.id = o.payment_method_id
LEFT JOIN checkout_payment_sessions s ON s.order_id = o.id
LEFT JOIN order_admin_transitions t ON t.order_id = o.id AND t.new_status = 'COMPLETED';

-- A new order starts with the payment its method and amounts imply.
CREATE FUNCTION order_payments_create() RETURNS TRIGGER LANGUAGE PLPGSQL AS $$
DECLARE
    method TEXT;
    result TEXT;
BEGIN
    SELECT COALESCE((SELECT code FROM payment_methods WHERE id = NEW.payment_method_id), 'COD') INTO method;
    result := order_payment_status(NEW.cash_payable_vnd, method, NEW.status);
    INSERT INTO order_payments (order_id, method_code, status, amount_vnd, points_used_vnd, paid_at, refunded_at, created_at)
    VALUES (NEW.id, method, result, NEW.cash_payable_vnd, NEW.points_used_vnd,
            CASE WHEN result IN ('PAID', 'REFUNDED') THEN COALESCE(NEW.completed_at, NEW.placed_at) END,
            CASE WHEN result = 'REFUNDED' THEN NEW.cancelled_at END, NEW.placed_at);
    RETURN NEW;
END $$;
CREATE TRIGGER ct_orders_create_payment AFTER INSERT ON orders
    FOR EACH ROW EXECUTE FUNCTION order_payments_create();

-- Completing a COD order collects the cash. Cancelling voids an unpaid record and refunds a paid one.
CREATE FUNCTION order_payments_follow_status() RETURNS TRIGGER LANGUAGE PLPGSQL AS $$
BEGIN
    IF NEW.status = 'COMPLETED' THEN
        UPDATE order_payments SET status = 'PAID', paid_at = NEW.completed_at
         WHERE order_id = NEW.id AND status = 'UNPAID';
    ELSIF NEW.status = 'CANCELLED' THEN
        UPDATE order_payments SET status = 'VOID' WHERE order_id = NEW.id AND status = 'UNPAID';
        UPDATE order_payments SET status = 'REFUNDED', refunded_at = NEW.cancelled_at WHERE order_id = NEW.id AND status = 'PAID';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER ct_orders_payment_follows_status AFTER UPDATE ON orders
    FOR EACH ROW WHEN (OLD.status IS DISTINCT FROM NEW.status) EXECUTE FUNCTION order_payments_follow_status();

-- Identity and amounts never change. Only UNPAID may move to PAID or VOID, and only PAID to REFUNDED.
CREATE FUNCTION order_payments_guard() RETURNS TRIGGER LANGUAGE PLPGSQL AS $$
BEGIN
    IF TG_OP = 'DELETE'
       OR ROW(NEW.order_id, NEW.method_code, NEW.amount_vnd, NEW.points_used_vnd, NEW.created_at)
          IS DISTINCT FROM ROW(OLD.order_id, OLD.method_code, OLD.amount_vnd, OLD.points_used_vnd, OLD.created_at)
       OR (NEW.status <> OLD.status AND NOT ((OLD.status = 'UNPAID' AND NEW.status IN ('PAID', 'VOID'))
                                         OR (OLD.status = 'PAID' AND NEW.status = 'REFUNDED')))
       OR (OLD.status IN ('VOID', 'REFUNDED') AND ROW(NEW.*) IS DISTINCT FROM ROW(OLD.*)) THEN
        RAISE EXCEPTION 'Order payment is immutable apart from its lifecycle' USING ERRCODE = '23514', CONSTRAINT = 'ct_order_payments_guard';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER ct_order_payments_guard BEFORE UPDATE OR DELETE ON order_payments
    FOR EACH ROW EXECUTE FUNCTION order_payments_guard();
