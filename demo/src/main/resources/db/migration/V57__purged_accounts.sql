ALTER TABLE users ADD COLUMN purged_at TIMESTAMPTZ;
ALTER TABLE users ALTER COLUMN username DROP NOT NULL;
ALTER TABLE users ALTER COLUMN username_key DROP NOT NULL;

-- Convert tombstones written by the previous cleanup job.
UPDATE users SET purged_at = CURRENT_TIMESTAMP, username = NULL
WHERE account_status = 'INACTIVE' AND deactivated_at IS NULL
  AND email IS NULL AND password IS NULL AND username = 'deleted-' || id;

ALTER TABLE users ADD CONSTRAINT ck_users_purged_identity CHECK (
    (purged_at IS NULL AND username IS NOT NULL)
    OR (purged_at IS NOT NULL AND account_status = 'INACTIVE'
        AND username IS NULL AND email IS NULL AND password IS NULL AND deactivated_at IS NULL)
);

CREATE TABLE account_media_deletions (
    object_key VARCHAR(512) PRIMARY KEY,
    ready_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_account_media_deletions_ready ON account_media_deletions (ready_at, object_key);
CREATE INDEX idx_users_purge_candidates ON users (id) WHERE account_status = 'INACTIVE' AND deactivated_at IS NOT NULL;

-- Recover orphaned uploads from accounts purged by the previous job.
WITH removed AS (
    DELETE FROM image_uploads i
    USING users owner
    WHERE owner.id = i.owner_user_id AND owner.purged_at IS NOT NULL
      AND NOT EXISTS (SELECT FROM users u WHERE u.profile_image_id = i.id)
      AND NOT EXISTS (SELECT FROM product_review_images r WHERE r.image_id = i.id)
      AND NOT EXISTS (SELECT FROM product_images p WHERE p.source_image_id = i.id)
      AND NOT EXISTS (SELECT FROM homepage_banners b WHERE b.image_id = i.id)
    RETURNING i.staging_key, i.final_key, i.expires_at
)
INSERT INTO account_media_deletions (object_key, ready_at)
    SELECT staging_key, expires_at FROM removed
    UNION ALL
    SELECT final_key, CURRENT_TIMESTAMP FROM removed WHERE final_key IS NOT NULL
ON CONFLICT DO NOTHING;

-- Older reset tokens did not record the recipient or enforce the current eligibility rules.
DELETE FROM password_reset_tokens;
CREATE INDEX idx_password_reset_tokens_expiry ON password_reset_tokens (expires_at, id);
