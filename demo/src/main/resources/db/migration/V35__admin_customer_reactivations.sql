ALTER TABLE admin_customer_suspensions ADD COLUMN id BIGINT GENERATED ALWAYS AS IDENTITY;
ALTER TABLE admin_customer_suspensions DROP CONSTRAINT admin_customer_suspensions_pkey;
ALTER TABLE admin_customer_suspensions ADD PRIMARY KEY (id);
CREATE INDEX idx_admin_customer_suspensions_customer ON admin_customer_suspensions(customer_id);

CREATE TABLE admin_customer_reactivations (
    customer_id BIGINT NOT NULL REFERENCES users(id),
    verification_case_reference VARCHAR(128) NOT NULL
        CHECK (length(trim(verification_case_reference)) > 0),
    actor_user_id BIGINT NOT NULL REFERENCES users(id),
    previous_status VARCHAR(16) NOT NULL CHECK (previous_status = 'SUSPENDED'),
    new_status VARCHAR(16) NOT NULL CHECK (new_status = 'ACTIVE'),
    reactivated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (customer_id, verification_case_reference),
    CHECK (customer_id <> actor_user_id)
);

CREATE FUNCTION reject_admin_customer_history_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Administrative customer history is immutable' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER admin_customer_suspensions_immutable
    BEFORE UPDATE OR DELETE ON admin_customer_suspensions
    FOR EACH ROW EXECUTE FUNCTION reject_admin_customer_history_mutation();

CREATE TRIGGER admin_customer_reactivations_immutable
    BEFORE UPDATE OR DELETE ON admin_customer_reactivations
    FOR EACH ROW EXECUTE FUNCTION reject_admin_customer_history_mutation();
