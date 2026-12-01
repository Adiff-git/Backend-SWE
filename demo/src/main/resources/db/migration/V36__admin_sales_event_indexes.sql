CREATE INDEX idx_orders_sales_completed_at ON orders (completed_at) WHERE status = 'COMPLETED';
CREATE INDEX idx_orders_sales_cancelled_at ON orders (cancelled_at) WHERE status = 'CANCELLED';
