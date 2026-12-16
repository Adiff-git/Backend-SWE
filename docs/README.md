# API documentation

[OpenAPI 3.1 contract](openapi.json) covers 141 controller operations, two Google framework routes and the product-share HEAD across 122 paths on `draft/version-1`.

Use the backend origin as the server URL. In local Docker development, [Swagger UI](http://localhost:18081/swagger-ui/index.html) and [runtime OpenAPI JSON](http://localhost:18081/v3/api-docs) expose the enabled controller routes. The standalone contract includes request and response examples, framework routes, and parameters read directly from the HTTP request.

## Authentication

- Log in at `POST /api/auth/login`. Read the access JWT from the `Authorization` response header and send it as a Bearer token on protected requests. Refresh and logout use the refresh token from the JSON body.
- Registration returns a pending challenge. Confirm the emailed code and registration credential at `POST /api/auth/registration-verifications/confirm`.
- Signed-out customers request a reset email at `POST /api/auth/password-reset/request` and submit the token and new password at `POST /api/auth/password-reset`. Successful reset revokes existing sessions. Both routes can return `429`.
- `POST /api/auth/account/deactivate` requires the customer's current local password and revokes their sessions. Administrator accounts are ineligible.
- Google and verification flows depend on the corresponding server configuration. Google sign-in uses frontend S256 PKCE and a browser correlation cookie. Connecting Google to an existing account requires a signed-in session and fresh account proof.

## Orders, checkout and points

| Operation | Contract |
| --- | --- |
| `GET /api/me/orders` | List the signed-in customer's orders. Filter by `status` and independently optional `from` (inclusive) and `to` (exclusive) on `placedAt`. Filtering precedes counting and pagination. |
| `GET /api/me/orders/{orderId}` | Read historical snapshots, the confirmed status timeline, payment details, the cash and points split, and any VNPAY cancellation decision. |
| `GET /api/me/payment-methods` | List enabled payment methods with available integrations. Use the returned ID for checkout. |
| `POST /api/me/cart/checkout` | Send one `Idempotency-Key`, `addressId`, `paymentMethodId`, and optionally `note` and `pointsToUse`. COD returns `201` with an order receipt. VNPAY returns `202` while processing or `200` for a terminal payment session. Follow the returned `Location`. |
| `GET /api/me/checkout/payments/{paymentId}` | Read the owner's VNPAY payment session. |
| `POST /api/me/orders/{orderId}/cancel` | COD cancels immediately with `204` if eligible. A confirmed VNPAY order requires a reason and returns `202` for an open request or `200` for a refunded request. |
| `GET /api/me/points` and `GET /api/me/points/ledger` | Read the buyer's balance or paginated ledger. One point equals one VND. |
| `GET /api/admin/order-cancellation-requests` | List paid-order cancellation requests and open their details. Approval cancels the order and credits points. Rejection closes the request. |
| `GET /api/admin/users/{userId}/points` and `POST /api/admin/users/{userId}/points/cash-out` | View a customer's balance and ledger or record an idempotent cash-out. |

Customer order reads and cancellation require `MANAGE_ORDER`. Checkout, payment session and buyer points reads require `MANAGE_CHECKOUT`. Administrator order and points operations require `ROLE_ADMIN`. Role and permission checks use current account state.

To filter orders placed on December 13 in Vietnam time, send `from=2026-12-13T00:00:00%2B07:00&to=2026-12-14T00:00:00%2B07:00`. Use each date bound at most once. Equal or reversed bounds return `400`.

A voucher can be scoped to one category and its descendants. Only eligible lines contribute to its discount and minimum subtotal. The administration contract describes editing the scope in `AdminVoucherDefinition` and `AdminVoucherPatch`.

## Discovery, store settings and sales

| Operation | Contract |
| --- | --- |
| `GET /api/brands` and `GET /api/categories/{id}/filters` | Populate brand choices, category price bounds and technical specification filters. |
| `GET /api/products` and `GET /api/products/popular` | Filter for in-stock or on-sale products and adjust the popularity lookback with `windowDays`. |
| `GET /api/me/recently-viewed` | Read the signed-in customer's recently viewed published products, with one result per product. |
| `GET /api/store` and `PUT /api/admin/store-settings` | Read the current shipping fee or update the fee and payment method settings. Checkout snapshots the configured shipping fee. |
| `GET /api/admin/sales/statistics` and `GET /api/admin/sales/statistics/export` | Read sales statistics and download a CSV for the same filters, time zone and top-products page. |

## Other integration guides

- [Chat](chat.md) covers the shopping assistant and the optional conversation history.
- [Product sharing](product-sharing/frontend-integration.md) covers short links and public redirects.
- [Catalog enhancement](catalog-enhancement/) covers catalog and search integrations.
- [Comparisons and vouchers](COMPARE_PRODUCTS_AND_VOUCHERS_FRONTEND_INTEGRATION.md) covers product comparison and voucher administration.
- [Recommendation API](recommendation-openapi.yaml) and [behavior event API](user-behavior-openapi.yaml) describe their respective features.

The route inventory was compared with Spring MVC and Springdoc with identity features enabled. The Google routes are registered by Spring Security, and Spring MVC provides HEAD for the product-share GET. Middleware routes such as Swagger itself and fallback handlers are infrastructure.
