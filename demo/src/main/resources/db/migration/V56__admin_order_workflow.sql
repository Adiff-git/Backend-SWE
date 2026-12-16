ALTER TABLE order_admin_transitions DROP CONSTRAINT order_admin_transitions_pkey;
ALTER TABLE order_admin_transitions DROP CONSTRAINT ck_admin_order_terminal_transition;

ALTER TABLE order_admin_transitions
    ADD CONSTRAINT pk_order_admin_transitions PRIMARY KEY (order_id, new_status),
    ADD CONSTRAINT ck_admin_order_transition CHECK (
        (previous_status = 'PENDING' AND new_status = 'CONFIRMED')
        OR (previous_status = 'CONFIRMED' AND new_status = 'SHIPPING')
        OR (previous_status = 'SHIPPING' AND new_status = 'COMPLETED')
        OR (previous_status IN ('PENDING', 'CONFIRMED') AND new_status = 'CANCELLED')
    );
