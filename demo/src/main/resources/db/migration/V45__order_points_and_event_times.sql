-- Orders record how much of the total was paid with points and how much is payable in cash.
-- Cash payable is NUMERIC like payable_total, so very large legacy amounts stay valid. For COD the cash is due on delivery. For VNPAY it is the captured amount. Legacy orders used no points.
ALTER TABLE orders ADD COLUMN points_used_vnd BIGINT NOT NULL DEFAULT 0;
ALTER TABLE orders ADD COLUMN cash_payable_vnd NUMERIC;
UPDATE orders SET cash_payable_vnd = payable_total;
-- Fire the deferred order triggers now so the later ALTER TABLE statements are allowed.
SET CONSTRAINTS ALL IMMEDIATE;
ALTER TABLE orders ALTER COLUMN cash_payable_vnd SET NOT NULL;
-- Writers that do not know about points (legacy paths and fixtures) get all cash payable.
CREATE FUNCTION default_order_cash_payable() RETURNS TRIGGER LANGUAGE PLPGSQL AS $$
BEGIN
    NEW.cash_payable_vnd := COALESCE(NEW.cash_payable_vnd, NEW.payable_total - NEW.points_used_vnd);
    RETURN NEW;
END $$;
CREATE TRIGGER ct_orders_default_cash_payable BEFORE INSERT ON orders
    FOR EACH ROW EXECUTE FUNCTION default_order_cash_payable();
ALTER TABLE orders ADD CONSTRAINT ck_orders_points CHECK (
    points_used_vnd >= 0 AND cash_payable_vnd >= 0 AND payable_total = points_used_vnd + cash_payable_vnd);

CREATE OR REPLACE FUNCTION guard_order_checkout_fields() RETURNS TRIGGER LANGUAGE PLPGSQL AS $$
BEGIN
    IF ROW(NEW.shipping_fee, NEW.payment_method_id, NEW.customer_note, NEW.points_used_vnd)
        IS DISTINCT FROM ROW(OLD.shipping_fee, OLD.payment_method_id, OLD.customer_note, OLD.points_used_vnd) THEN
        RAISE EXCEPTION 'Order checkout fields are immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;
