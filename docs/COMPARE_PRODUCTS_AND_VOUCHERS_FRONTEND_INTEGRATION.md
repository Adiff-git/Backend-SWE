# Compare products and admin vouchers

## Compare products

Save ordered selections in browser LocalStorage under an application key such as `compare-products:v1`. Store product UUID and the optional variant UUID only. Read, parse and validate the array on page load. Deduplicate by product ID, cap selection at four, and enable comparison at two. A variant change replaces the choice for that product. When products expose different assigned category IDs, prompt the user to remove the incompatible selection. Use the server response as the final eligibility check.

Send a guest request without an Authorization header, or include the customer's valid Bearer token.

```http
POST /api/products/compare
Content-Type: application/json

{"items":[{"productId":"11111111-1111-4111-8111-111111111111","variantId":"33333333-3333-4333-8333-333333333333"},{"productId":"22222222-2222-4222-8222-222222222222"}]}
```

Example response with image URLs omitted by using null, and no review history.

```json
{
  "products": [
    {
      "productId":"11111111-1111-4111-8111-111111111111","variantId":"33333333-3333-4333-8333-333333333333",
      "sku":"LAPTOP-A","name":"Laptop A","brand":null,
      "category":{"id":"55555555-5555-4555-8555-555555555555","name":"Laptop"},"parentCategory":null,
      "primaryImageUrl":null,"originalPrice":{"amount":18000000,"currency":"VND"},
      "sellingPrice":{"amount":17000000,"currency":"VND"},"stockStatus":"OUT_OF_STOCK","averageRating":null,"reviewCount":0
    },
    {
      "productId":"22222222-2222-4222-8222-222222222222","variantId":"44444444-4444-4444-8444-444444444444",
      "sku":"LAPTOP-B","name":"Laptop B","brand":null,
      "category":{"id":"55555555-5555-4555-8555-555555555555","name":"Laptop"},"parentCategory":null,
      "primaryImageUrl":null,"originalPrice":{"amount":20000000,"currency":"VND"},
      "sellingPrice":{"amount":20000000,"currency":"VND"},"stockStatus":"IN_STOCK","averageRating":null,"reviewCount":0
    }
  ],
  "attributes":[{"key":"physical_ram","label":"RAM","values":[{"raw":"16000 MB","amount":16,"unit":"GB"},null]}]
}
```

Render columns from `products` and row labels from `attributes`. A cell at index i belongs to product i. Render null cells as N/A, prefer the normalized amount with its unit when present, and otherwise render the raw fact. Show stock status and keep out-of-stock products comparable. Refresh when opening comparison because prices, visibility and signed image URLs may change. A 400 means selections need correction. A 404 means at least one saved selection is no longer public or its variant is unavailable. Let the user change or remove the stale selection.

## Admin vouchers

All routes use an Admin Bearer token. Use the following request for a capped percentage voucher. A fixed voucher uses `FIXED_AMOUNT` with positive whole VND and omits the cap.

```http
POST /api/admin/vouchers
Authorization: Bearer <admin-token>
Content-Type: application/json

{"code":"WELCOME10","title":"Welcome voucher","description":"First purchase","discountType":"PERCENTAGE","discountValue":10,"minimumSubtotal":100000,"maximumDiscount":50000,"validFrom":null,"validUntil":null,"globalUsageLimit":100,"perCustomerUsageLimit":1,"enabled":true}
```

The code uses 1–64 uppercase letters, digits, underscores or hyphens. Title is required, up to 200 characters, and description is up to 2,000. The percentage range is greater than zero through 100, with at most two decimal places. Minimum subtotal and percentage cap are nonnegative whole VND. Usage limits are positive integers or null for unlimited. Validity dates are ISO-8601 instants or null, with inclusive start and exclusive expiry.

Example creation and detail response.

```json
{
  "id":42,
  "definition":{"code":"WELCOME10","title":"Welcome voucher","description":"First purchase","discountType":"PERCENTAGE","discountValue":10,"minimumSubtotal":100000,"maximumDiscount":50000,"validFrom":null,"validUntil":null,"globalUsageLimit":100,"perCustomerUsageLimit":1,"enabled":true},
  "status":"ACTIVE","redeemedCount":0,"remainingGlobalUsage":100,"grantCount":0
}
```

- List with `GET /api/admin/vouchers?q=welcome&type=PERCENTAGE&status=ACTIVE&sort=NEWEST&page=0&size=20`. The response contains `items,page,size,totalElements,totalPages`. Sort options are `NEWEST`, `OLDEST`, `CODE_ASC`, `CODE_DESC`. Page size is 1–100. Status options are `DISABLED`, `SCHEDULED`, `EXPIRED`, `EXHAUSTED`, `ACTIVE`.
- Load details with `GET /api/admin/vouchers/42`. Display `grantCount` separately from `redeemedCount`. A null `remainingGlobalUsage` means unlimited.
- Edit with `PATCH /api/admin/vouchers/42` and a body such as `{"description":null}`. Omitted fields retain their values. After issuance or redemption, enable editing only for title and description.
- Send `PATCH /api/admin/vouchers/42/status` with `{"enabled":false}` to deactivate. Use `{"enabled":true}` to reactivate a qualifying definition. Deactivation preserves history and grants.
- Send `POST /api/admin/vouchers/42/grants` with `{"customerId":95}` to issue to an active customer. A successful 201 returns `{"voucherId":42,"walletEntitlementId":456}`. The grant does not consume redemption capacity. A customer with any prior entitlement for the same definition cannot receive a duplicate direct grant.

Parse `application/problem+json` errors. Prompt for session recovery on 401 or for Admin access on 403. Show 400 validation details, refresh on stale 404s, and surface 409 conflicts such as duplicate codes, frozen fields, unavailable vouchers or duplicate grants.

## Customer wallet and checkout

Existing routes and payloads remain compatible. The customer loads `GET /api/me/vouchers`, selects a returned entitlement with `PUT /api/me/cart/voucher` using `{"walletEntitlementId":456}`, and submits the ordinary checkout request. Checkout uses the authoritative merchandise subtotal and stores the original discount. Payment and refund flows are outside this integration. Frontend source at `eed4193` had no comparison or voucher API implementation in `src` during inspection. Frontend runtime compatibility remains unverified.
