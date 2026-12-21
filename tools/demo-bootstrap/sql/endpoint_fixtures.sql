-- Run after verifying reviewed commerce distributions and advancing identity sequences.
CREATE TEMP TABLE endpoint_fixture_context ON COMMIT DROP AS
SELECT r.anchor_at AS anchor, a.id AS admin_id, b.id AS buyer_id, c.id AS checkout_id,
       n.id AS laptop_id, pm.id AS vnpay_id, cod.id AS cod_id
FROM bootstrap_import_runs r
JOIN users a ON a.username='demo_admin'
JOIN users b ON b.username='demo_cancellation'
JOIN users c ON c.username='demo_checkout'
JOIN categories n ON n.id='31549723-c1a2-56a6-a1a1-64da36e16f65' AND n.parent_category_id IS NOT NULL
JOIN payment_methods pm ON pm.code='VNPAY'
JOIN payment_methods cod ON cod.code='COD'
WHERE r.id=1;

INSERT INTO products(id,category_id,brand_id,name,description,status)
SELECT 'beae0010-0000-4000-8000-000000000001'::uuid,f.laptop_id,(SELECT id FROM brands ORDER BY id LIMIT 1),
       'Demo V55 Test Laptop','Synthetic laptop for API test scenarios.','PUBLISHED'
FROM endpoint_fixture_context f
UNION ALL
SELECT 'beae0010-0000-4000-8000-000000000002',f.laptop_id,(SELECT id FROM brands ORDER BY id LIMIT 1),
       'Demo V55 Draft Laptop','Synthetic draft for catalog administration.','DRAFT'
FROM endpoint_fixture_context f;

INSERT INTO product_variants(id,product_id,sku,option_combination,selling_price,base_price,technical_specifications)
VALUES ('beae0010-0000-4000-8000-000000000003','beae0010-0000-4000-8000-000000000001',
        'DEMO-V55-LAPTOP','{}',2000000,2000000,
        '{"schema_version":1,"values":{"physical_ram":{"value":16,"unit":"GB"},"installed_storage_gb":{"value":512,"unit":"GB"},
        "cpu_model":"Demo Processor","operating_system":"Linux","intended_usage":"Office"}}');
UPDATE inventory_balances SET stock=25 WHERE product_variant_id='beae0010-0000-4000-8000-000000000003';

INSERT INTO vouchers(code,title,discount_type,discount_value,minimum_subtotal,valid_from,valid_until,
                     enabled,global_usage_limit,per_customer_usage_limit,category_id,claimable_by_code)
SELECT v.code,v.title,'FIXED_AMOUNT',50000,500000,f.anchor-interval '1 day',f.anchor+interval '30 days',
       TRUE,100,1,v.category_id,TRUE
FROM endpoint_fixture_context f
CROSS JOIN LATERAL (VALUES ('DEMO_OPEN_CODE','Mã giảm giá 50.000 ₫',NULL::uuid),
                           ('DEMO_LAPTOP_CODE','Giảm 50.000 ₫ khi mua laptop',f.laptop_id)) v(code,title,category_id);

-- The importer tracks a separate object key with the same bytes as this reviewed image.
INSERT INTO product_images(id,product_id,object_key,alt_text,content_type,byte_size,width,height,display_order,is_primary,created_at)
SELECT 'beae0010-0000-4000-8000-000000000005','beae0010-0000-4000-8000-000000000001',
       'images/demo-bootstrap/v55/fixture-laptop','Ảnh minh họa laptop mẫu V55',i.content_type,i.byte_size,i.width,i.height,0,TRUE,f.anchor
FROM endpoint_fixture_context f CROSS JOIN LATERAL (SELECT content_type,byte_size,width,height FROM product_images ORDER BY product_id LIMIT 1) i;
INSERT INTO image_uploads(id,owner_user_id,staging_key,final_key,content_type,status,expires_at,created_at)
SELECT 'beae0010-0000-4000-8000-000000000004',f.admin_id,'demo-v55/banner-staging',i.object_key,i.content_type,
       'COMPLETED',f.anchor+interval '1 hour',f.anchor
FROM endpoint_fixture_context f JOIN product_images i ON i.id='beae0010-0000-4000-8000-000000000005';
INSERT INTO store_branches(display_order,name,address,opening_hours,active)
VALUES (0,'Chi nhánh TP. Hồ Chí Minh','100 đường Mẫu, TP. Hồ Chí Minh','08:00–21:00',TRUE),
       (1,'Chi nhánh tạm đóng','200 đường Mẫu, TP. Hồ Chí Minh',NULL,FALSE);
INSERT INTO homepage_banners(display_order,image_id,title,link_path,active)
VALUES (0,'beae0010-0000-4000-8000-000000000004','Bộ sưu tập laptop','/products',TRUE);
INSERT INTO homepage_featured_products(display_order,product_id)
VALUES (0,'beae0010-0000-4000-8000-000000000001');
UPDATE store_settings s SET shipping_fee=45000,version=1,updated_by=f.admin_id,updated_at=f.anchor
FROM endpoint_fixture_context f WHERE s.id=1;
INSERT INTO store_settings_revisions(version,actor_user_id,changed_at,snapshot)
SELECT s.version,f.admin_id,f.anchor,jsonb_build_object(
    'version',s.version,'store',jsonb_build_object('name',s.store_name,'hotline',s.hotline,'email',s.support_email),
    'shippingFee',s.shipping_fee,
    'branches',(SELECT jsonb_agg(jsonb_build_object('name',name,'address',address,'phone',phone,
                                 'openingHours',opening_hours,'active',active) ORDER BY display_order) FROM store_branches),
    'banners',(SELECT jsonb_agg(jsonb_build_object('imageId',image_id,'title',title,'subtitle',subtitle,'linkPath',link_path,
                                'active',active,'startsAt',starts_at,'endsAt',ends_at) ORDER BY display_order) FROM homepage_banners),
    'featuredProductIds',(SELECT jsonb_agg(product_id ORDER BY display_order) FROM homepage_featured_products),
    'paymentMethods',(SELECT jsonb_agg(jsonb_build_object('code',code,'name',name,'enabled',active,
                                       'integrationAvailable',code='COD') ORDER BY id) FROM payment_methods))
FROM store_settings s CROSS JOIN endpoint_fixture_context f WHERE s.id=1;

-- Paid test orders are captured snapshots. Fixture payment URLs stay local and are never payable.
INSERT INTO orders(customer_id,order_number,placed_at,status,recipient_name_snapshot,recipient_phone_snapshot,
                   delivery_address_snapshot,merchandise_total,payable_total,completed_at,inventory_managed,
                   shipping_fee,payment_method_id,customer_note)
SELECT f.buyer_id,o.number,f.anchor-interval '3 hours',o.status,a.recipient_name,a.recipient_phone,a.address_text,
       2000000,2045000,CASE WHEN o.status='COMPLETED' THEN f.anchor-interval '1 hour' END,
       FALSE,45000,o.method,'Vui lòng gọi trước khi giao hàng.'
FROM endpoint_fixture_context f JOIN addresses a ON a.user_id=f.buyer_id AND a.is_default
CROSS JOIN LATERAL (VALUES ('DEMO-V55-VNPAY-APPROVE','CONFIRMED',f.vnpay_id),
                           ('DEMO-V55-VNPAY-REJECT','CONFIRMED',f.vnpay_id),
                           ('DEMO-V55-COD-COMPLETED','COMPLETED',f.cod_id)) o(number,status,method);
INSERT INTO order_items(order_id,product_id,product_variant_id,product_name_snapshot,variant_sku_snapshot,
                        variant_options_snapshot,quantity,unit_price_snapshot,line_total,original_unit_price_snapshot,
                        direct_unit_discount_snapshot,pricing_instant_snapshot)
SELECT o.id,p.id,v.id,p.name,v.sku,v.option_combination,1,2000000,2000000,2000000,0,o.placed_at
FROM orders o JOIN products p ON p.id='beae0010-0000-4000-8000-000000000001'
JOIN product_variants v ON v.product_id=p.id
WHERE o.order_number IN ('DEMO-V55-VNPAY-APPROVE','DEMO-V55-VNPAY-REJECT','DEMO-V55-COD-COMPLETED');
INSERT INTO order_admin_transitions(order_id,actor_user_id,previous_status,new_status,transitioned_at)
SELECT o.id,f.admin_id,'SHIPPING','COMPLETED',o.completed_at FROM orders o CROSS JOIN endpoint_fixture_context f
WHERE o.order_number='DEMO-V55-COD-COMPLETED';
UPDATE order_payments pay SET confirmed_by=f.admin_id FROM orders o CROSS JOIN endpoint_fixture_context f
WHERE pay.order_id=o.id AND o.order_number='DEMO-V55-COD-COMPLETED';

INSERT INTO checkout_requests(user_id,idempotency_key,fingerprint_version,request_fingerprint,payment_method_id,created_at)
SELECT COALESCE(o.customer_id,f.checkout_id), k.key,6,repeat('0',64),f.vnpay_id,f.anchor-interval '3 hours'
FROM endpoint_fixture_context f
CROSS JOIN (VALUES ('demo-v55-fixture-approve','DEMO-V55-VNPAY-APPROVE'),('demo-v55-fixture-reject','DEMO-V55-VNPAY-REJECT'),
                   ('demo-v55-fixture-credit',NULL),('demo-v55-fixture-expired',NULL)) k(key,number)
LEFT JOIN orders o ON o.order_number=k.number;
INSERT INTO checkout_payment_sessions(checkout_request_id,user_id,order_id,state,quote_total_vnd,cash_payable_vnd,
                                     quoted_at,expires_at,hold_until,paid_at,credited_at,holds_resolved_at,
                                     terminal_code,txn_ref,wire_amount,pay_create_date,pay_expire_date,payment_url,created_at,updated_at)
SELECT r.id,r.user_id,o.id,s.state,s.amount,s.amount,r.created_at,r.created_at+interval '15 minutes',
       r.created_at+interval '30 minutes',CASE WHEN s.state<>'EXPIRED' THEN r.created_at+interval '5 minutes' END,
       CASE WHEN s.state='RECOVERY_CREDITED' THEN f.anchor-interval '1 hour' END,
       f.anchor-interval '1 hour','DEMOONLY',s.txn_ref,s.amount*100,
       to_char(r.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh','YYYYMMDDHH24MISS'),
       to_char((r.created_at+interval '15 minutes') AT TIME ZONE 'Asia/Ho_Chi_Minh','YYYYMMDDHH24MISS'),
       'http://127.0.0.1/fixtures/non-payable',r.created_at,f.anchor
FROM checkout_requests r CROSS JOIN endpoint_fixture_context f
JOIN (VALUES ('demo-v55-fixture-approve','DEMO-V55-VNPAY-APPROVE','ORDER_CREATED',2045000,'DEMOV55APPROVE'),
             ('demo-v55-fixture-reject','DEMO-V55-VNPAY-REJECT','ORDER_CREATED',2045000,'DEMOV55REJECT'),
             ('demo-v55-fixture-credit',NULL,'RECOVERY_CREDITED',250000,'DEMOV55CREDIT'),
             ('demo-v55-fixture-expired',NULL,'EXPIRED',2045000,'DEMOV55EXPIRED')) s(key,number,state,amount,txn_ref)
     ON s.key=r.idempotency_key LEFT JOIN orders o ON o.order_number=s.number;
UPDATE order_payments p SET payment_session_id=s.id FROM checkout_payment_sessions s
WHERE p.order_id=s.order_id AND s.txn_ref IN ('DEMOV55APPROVE','DEMOV55REJECT');
INSERT INTO order_cancellation_requests(order_id,user_id,reason,requested_at)
SELECT o.id,o.customer_id,'Tôi đặt nhầm sản phẩm và muốn hủy đơn hàng.',f.anchor-interval '30 minutes'
FROM orders o CROSS JOIN endpoint_fixture_context f
WHERE o.order_number IN ('DEMO-V55-VNPAY-APPROVE','DEMO-V55-VNPAY-REJECT');
WITH credit AS (
    INSERT INTO point_ledger(user_id,entry_type,amount,balance_after,payment_session_id,created_at)
    SELECT user_id,'PAYMENT_CREDIT',cash_payable_vnd::bigint,cash_payable_vnd::bigint,id,credited_at
    FROM checkout_payment_sessions WHERE txn_ref='DEMOV55CREDIT'
    RETURNING user_id,balance_after
)
UPDATE users u SET points=c.balance_after FROM credit c WHERE u.id=c.user_id;
