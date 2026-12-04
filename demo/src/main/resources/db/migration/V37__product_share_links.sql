CREATE TABLE product_share_links (
    short_code VARCHAR(8) COLLATE "C" PRIMARY KEY,
    product_id UUID UNIQUE REFERENCES products(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    share_request_count BIGINT NOT NULL DEFAULT 0 CHECK (share_request_count >= 0),
    link_visit_count BIGINT NOT NULL DEFAULT 0 CHECK (link_visit_count >= 0),
    CONSTRAINT ck_product_share_links_short_code CHECK (short_code ~ '^[0-9A-Za-z]{8}$')
);
