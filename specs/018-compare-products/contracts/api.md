# API

POST /api/products/compare is public. Send {"items":[{"productId":"<UUID>","variantId":"<UUID>"},{"productId":"<UUID>"}]}. Returns ordered columns and ordered attribute rows with aligned nullable cells. Invalid requests and incompatible categories return 400; missing or non-public selections return 404. Availability is a stock status string.

## Response

- `products[]` preserves request order. Each column includes `productId`, `variantId`, `sku`, `name`, nullable `brand`, `category`, nullable `parentCategory`, nullable `primaryImageUrl`, `originalPrice`, `sellingPrice`, `stockStatus`, nullable `averageRating`, and `reviewCount`.
- Each price is `{amount,currency}` in whole VND. Category summaries contain `id,name`; brand adds `code`.
- Each `attributes[]` item has `key,label,values`. Values are parallel to products and contain either null or `{raw,amount,unit}`. When normalization is unavailable, `amount` and `unit` are null. Only known public fact keys are surfaced.
- Read status can be `IN_STOCK`, `OUT_OF_STOCK`, or `INVENTORY_UNAVAILABLE`. Stock does not affect comparison eligibility.
- Errors are the existing `application/problem+json` shape. An unusable submitted bearer credential can produce 401. A client doing a guest request should omit that header.
