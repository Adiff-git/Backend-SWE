-- Configurable flat shipping fee on store_settings (default preserves existing 30,000 VND).
ALTER TABLE store_settings
    ADD COLUMN shipping_fee BIGINT NOT NULL DEFAULT 30000,
    ADD CONSTRAINT ck_store_settings_shipping_fee CHECK (shipping_fee >= 0 AND shipping_fee <= 10000000);

-- Relax orders.shipping_fee constraint from hardcoded 30,000 to any non-negative integer VND.
-- Historical orders remain immutable via ct_orders_checkout_fields.
ALTER TABLE orders DROP CONSTRAINT ck_orders_checkout_fields;
ALTER TABLE orders ADD CONSTRAINT ck_orders_checkout_fields CHECK (
    (payment_method_id IS NULL AND shipping_fee = 0 AND customer_note IS NULL)
    OR (payment_method_id IS NOT NULL
        AND shipping_fee::TEXT NOT IN ('NaN', 'Infinity', '-Infinity')
        AND shipping_fee >= 0 AND TRUNC(shipping_fee) = shipping_fee
        AND (customer_note IS NULL OR CHAR_LENGTH(customer_note) <= 500))
);

-- Relax receipt v4 validation (also delegated by v5) from hardcoded 30,000 to non-negative VND.
CREATE OR REPLACE FUNCTION checkout_receipt_v4_is_valid(body JSONB) RETURNS BOOLEAN LANGUAGE PLPGSQL IMMUTABLE AS $$
DECLARE header JSONB := body->'order'; shipping NUMERIC; payable NUMERIC;
BEGIN
    IF NOT header ?& ARRAY['shippingFee', 'paymentMethodId', 'note']
        OR NOT checkout_money_is_valid(header->'shippingFee')
        OR NOT checkout_money_is_valid(header->'payableTotal')
        OR JSONB_TYPEOF(header->'paymentMethodId') IS DISTINCT FROM 'number'
        OR (header->>'paymentMethodId') !~ '^[1-9][0-9]*$'
        OR (header->>'paymentMethodId')::BIGINT <= 0
        OR JSONB_TYPEOF(header->'note') NOT IN ('string', 'null')
        OR CHAR_LENGTH(header->>'note') > 500 THEN RETURN FALSE; END IF;
    shipping := (header->'shippingFee'->>'amount')::NUMERIC;
    payable := (header->'payableTotal'->>'amount')::NUMERIC;
    IF shipping < 0 OR payable < shipping THEN RETURN FALSE; END IF;
    -- Reuse v3 validation for merchandise, voucher and item snapshots.
    RETURN checkout_receipt_v3_is_valid(JSONB_SET(body, '{order}',
        (header - ARRAY['shippingFee', 'paymentMethodId', 'note']) ||
            JSONB_BUILD_OBJECT('payableTotal',JSONB_BUILD_OBJECT('amount',payable-shipping,'currency','VND'))));
EXCEPTION WHEN OTHERS THEN RETURN FALSE;
END $$;
