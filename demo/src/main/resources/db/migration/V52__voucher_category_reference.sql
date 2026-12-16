-- A voucher with no category applies to every product; otherwise only to products in that category (and its descendants).
ALTER TABLE vouchers ADD COLUMN category_id UUID REFERENCES categories(id) ON DELETE RESTRICT;
CREATE INDEX idx_vouchers_category_id ON vouchers (category_id) WHERE category_id IS NOT NULL;
