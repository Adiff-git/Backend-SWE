-- Indexes supporting UC-018 recently viewed products and deterministic popularity scoring.
CREATE INDEX IF NOT EXISTS idx_behavior_customer_type_product_time
    ON user_behavior_events (customer_id, event_type, product_id, occurred_at DESC);

CREATE INDEX IF NOT EXISTS idx_behavior_type_time_product
    ON user_behavior_events (event_type, occurred_at DESC, product_id);

CREATE INDEX IF NOT EXISTS idx_cart_items_added_at_product
    ON cart_items (added_at DESC, product_id);
