CREATE INDEX idx_product_reviews_author_id_created_at_id
    ON product_reviews (author_id, created_at DESC, id DESC);
