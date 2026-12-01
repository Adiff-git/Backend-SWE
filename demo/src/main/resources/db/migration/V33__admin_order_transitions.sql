CREATE TABLE order_admin_transitions (
    order_id BIGINT PRIMARY KEY REFERENCES orders(id),
    actor_user_id BIGINT NOT NULL REFERENCES users(id),
    previous_status TEXT NOT NULL,
    new_status TEXT NOT NULL,
    transitioned_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_admin_order_terminal_transition CHECK (
        (previous_status IN ('PENDING', 'CONFIRMED') AND new_status = 'CANCELLED')
        OR (previous_status = 'SHIPPING' AND new_status = 'COMPLETED')
    )
);

CREATE INDEX idx_orders_admin_placement ON orders (placed_at DESC, id DESC);
