# Admin Sales HTTP API

GET /api/admin/sales/overview. Query from, to, page, size, sort=units|value, categoryId UUID, q (literal case-insensitive substring of the displayed historical snapshot, up to 100 characters). Product filters apply to product rows only. Default sort units, page 0, size 20; caps 100 rows and offset 10,000. UTC [from,to), both or neither, at most 366 UTC calendar dates; default from UTC midnight 29 days ago to request time. Format ISO timestamp with offset and up to microsecond precision.

Response contains period (from, to, timezone), asOf, ordersPlaced, completedOrders, cancelledOrders, completedOrderValue, completedUnitsSold, unlinkedProducts (unitsSold and merchandiseSalesValue), dailyTrend (date, completedOrders, completedOrderValue, unitsSold) and topProducts (items, page, size, totalElements, totalPages). Product rows include productId, productNameSnapshot, status, onHand, unitsSold and merchandiseSalesValue. Counts/quantities are integral. Money is an exact integer VND SellingPrice. Current onHand is null if there are no live variants or any live variant balance is unavailable. Completed order value has no settlement semantics.

HTTP 200 with private, no-store; 400 invalid request; 401 missing/invalid current session; 403 wrong authority. Requires active current-session ROLE_ADMIN.
