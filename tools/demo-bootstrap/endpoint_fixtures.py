"""Synthetic V55 API scenarios layered onto the reviewed commerce dataset."""
from pathlib import Path

import bcrypt

from bootstrap import require

ADMIN_USERNAME = 'demo_admin'
FIXTURE_PRODUCT_ID = 'beae0010-0000-4000-8000-000000000001'
FIXTURE_IMAGE_ID = 'beae0010-0000-4000-8000-000000000005'
FIXTURE_IMAGE_KEY = 'images/demo-bootstrap/v55/fixture-laptop'
EXTRA_ROWS = {
    'users': 1, 'user_roles': 1, 'products': 2, 'product_variants': 1, 'product_images': 1, 'inventory_balances': 1,
    'vouchers': 2, 'store_settings': 1, 'store_branches': 2, 'image_uploads': 1,
    'homepage_banners': 1, 'homepage_featured_products': 1, 'store_settings_revisions': 1,
    'orders': 3, 'order_items': 3, 'order_payments': 3, 'order_admin_transitions': 1,
    'checkout_requests': 4, 'checkout_payment_sessions': 4, 'order_cancellation_requests': 2, 'point_ledger': 1,
}


def endpoint_fixture_image(images):
    """Reuse the bytes of a reviewed image under an independently tracked fixture key."""
    source = min(images, key=lambda image: image['product_id'])
    return {**source, 'id': FIXTURE_IMAGE_ID, 'product_id': FIXTURE_PRODUCT_ID,
            'object_key': FIXTURE_IMAGE_KEY, 'alt_text': 'Ảnh minh họa laptop mẫu V55'}


def import_endpoint_fixtures(connection, anchor, admin_password, base_counts):
    from database import business_population

    password_hash = bcrypt.hashpw(admin_password.encode(), bcrypt.gensalt(rounds=10)).decode()
    admin = connection.execute(
        """INSERT INTO users(username, display_name, email, password, account_status, joined_at, email_verified_at)
           VALUES (%s,'Quản trị viên mẫu','demo_admin@demo.example.invalid',%s,'ACTIVE',
                   %s::timestamptz-interval '30 days',%s::timestamptz-interval '30 days') RETURNING id""",
        (ADMIN_USERNAME, password_hash, anchor, anchor),
    ).fetchone()['id']
    connection.execute("INSERT INTO roles(name) VALUES ('ADMIN')")
    connection.execute("INSERT INTO user_roles(user_id,role_id) SELECT %s,id FROM roles WHERE name='ADMIN'", (admin,))
    connection.execute((Path(__file__).parent / 'sql/endpoint_fixtures.sql').read_text(encoding='utf-8'))

    expected = dict(base_counts)
    for table, extra in EXTRA_ROWS.items():
        expected[table] = expected.get(table, 0) + extra
    require(business_population(connection) == expected, 'FIXTURE_COUNT',
            'Synthetic endpoint scenarios did not produce their exact expected row counts', 5)
    return dict(EXTRA_ROWS)
