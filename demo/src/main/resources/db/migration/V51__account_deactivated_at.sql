-- When the owner deactivated the account (account_status = INACTIVE). Signing in again clears it; after the retention
-- period (30 days by default) a scheduled job removes the account's personal data and frees its email and username.
ALTER TABLE users ADD COLUMN deactivated_at TIMESTAMPTZ;
CREATE INDEX idx_users_deactivated_at ON users (deactivated_at) WHERE account_status = 'INACTIVE';
