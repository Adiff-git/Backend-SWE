CREATE TABLE direct_discounts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name TEXT NOT NULL CHECK (name ~ '[^[:space:]]'),
    percentage NUMERIC NOT NULL CHECK (
        percentage::TEXT NOT IN ('NaN', 'Infinity', '-Infinity')
        AND percentage > 0 AND percentage <= 100 AND percentage = TRUNC(percentage, 2)
    ),
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    starts_at TIMESTAMPTZ,
    ends_at TIMESTAMPTZ,
    CONSTRAINT ck_direct_discount_window CHECK (starts_at IS NULL OR ends_at IS NULL OR starts_at < ends_at)
);

ALTER TABLE products ADD COLUMN direct_discount_id UUID REFERENCES direct_discounts(id);
CREATE INDEX idx_products_direct_discount_id ON products(direct_discount_id) WHERE direct_discount_id IS NOT NULL;

-- Preserve each existing configuration independently. Equal rates do not establish shared intent.
INSERT INTO direct_discounts(id, name, percentage, enabled, starts_at, ends_at)
SELECT id, name, sale_percentage, sale_enabled, sale_starts_at, sale_ends_at
FROM products
WHERE sale_percentage IS NOT NULL;

UPDATE products SET direct_discount_id = id WHERE sale_percentage IS NOT NULL;

-- Validate the product updates before changing the table with deferred events pending.
SET CONSTRAINTS ALL IMMEDIATE;

ALTER TABLE products
    DROP COLUMN sale_percentage,
    DROP COLUMN sale_enabled,
    DROP COLUMN sale_starts_at,
    DROP COLUMN sale_ends_at;
