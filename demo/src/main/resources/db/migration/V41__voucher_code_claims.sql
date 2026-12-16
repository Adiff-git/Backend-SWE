-- Customers may add a voucher to their wallet by entering its code only when
-- the administrator explicitly marks it claimable. Existing vouchers stay
-- grant-only so privately issued codes are not exposed.
ALTER TABLE vouchers ADD COLUMN claimable_by_code BOOLEAN NOT NULL DEFAULT FALSE;
