ALTER TABLE authentication_sessions DROP CONSTRAINT ck_authentication_sessions_revocation;
ALTER TABLE authentication_sessions ADD CONSTRAINT ck_authentication_sessions_revocation CHECK (
    (revoked_at IS NULL AND revocation_reason IS NULL) OR
    (revoked_at IS NOT NULL AND revocation_reason IS NOT NULL AND
     revocation_reason IN ('LOGOUT','REFRESH_REUSE','PASSWORD_CHANGED','ACCOUNT_SUSPENDED'))
);

CREATE TABLE admin_customer_suspensions (
    customer_id BIGINT PRIMARY KEY REFERENCES users(id),
    actor_user_id BIGINT NOT NULL REFERENCES users(id),
    suspended_at TIMESTAMPTZ NOT NULL,
    reason VARCHAR(500) NOT NULL CHECK (length(trim(reason)) > 0),
    internal_note VARCHAR(500) NOT NULL CHECK (length(trim(internal_note)) > 0),
    CHECK (customer_id <> actor_user_id)
);

CREATE INDEX idx_users_admin_registration ON users(joined_at DESC, id DESC);
