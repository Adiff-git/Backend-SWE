# Current source audit

- OrderRepository, OrderReadServiceImpl and OrderConverter read owner-scoped aggregate snapshots. V23 stores order identity, totals, placement and recipient/item snapshots. V30 adds immutable direct-sale snapshots. No persisted payment status or general order updated timestamp exists.
- OrderServiceImpl delegates managed cancellation to InventoryService.releaseReservations and preserves first cancellation time/reason. OrderCompletionServiceImpl delegates managed completion to consumeReservations. OrderValidator is authoritative for legal source states and repeat behavior.
- CheckoutServiceImpl creates orders and reserves stock in its transaction. V25 constraints protect reservation state and balances. Admin Inventory uses balance locks and does not take order locks. Order operations can therefore retain Order → Inventory lock ordering.
- CatalogSecurityConfiguration grants its admin routes to current JWT ROLE_ADMIN via CurrentStateJwtConverter, which checks session and account. Existing customer Order policy stays scoped to /api/me/orders.
- PA4 UC-044 calls for actor/time/old/new audit. Inventory journal records stock adjustments only and Order has terminal timestamps without actor. An additive Order audit relation is needed.
