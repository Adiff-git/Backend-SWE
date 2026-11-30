# Feature specification — Admin Order Management

**Use case** UC-044 — Process Customer Orders<br>
**Actor** Administrator<br>
**Priority** Core<br>
**Source** Chạm Tech PA4, UC-044 v1.2. The design defines review and processing goals and leaves the additional administrator transition rules open.

## Existing system context

Customers can track and cancel their own eligible orders. Checkout creates orders and reserves stock. Cancellation releases reserved units, and the established internal completion operation consumes them. Order items and delivery data preserve their purchase-time values. The available states are PENDING, CONFIRMED, SHIPPING, COMPLETED, CANCELLED and FAILED. The system has no authoritative payment status or universal order last-updated timestamp.

## User scenarios and acceptance

### US1 — Find orders

An administrator filters the cross-customer list by exact order number, order state or placement date and navigates pages.

- Given orders with identical placement timestamps, sorting by either direction consistently breaks ties by ID.
- Given filters selecting two orders at page size one, each page contains its own row and reports the same totals. Pages past the result set show no items and preserve those totals.
- Invalid or repeated filters, a backwards date window, and out-of-range page parameters produce a validation error.

### US2 — Inspect an order

An administrator opens an order and sees the customer ID and display name, purchase-time item/option/price snapshots, totals, delivery snapshot, placement and terminal timestamps, any cancellation reason, and any administrator transition history.

- Given an item whose catalog data later changes, its purchase-time fields remain unchanged.
- Given an order that does not exist, the administrator receives a missing-resource response. Missing customer display name and optional order fields remain representable.
- The response contains no credentials, tokens, email address or live catalog metadata.

### US3 — Process an order

An administrator requests cancellation or completion. Order and inventory rules determine whether the operation is valid.

- PENDING or CONFIRMED can become CANCELLED. An inventory-managed order releases its exact reservation while physical stock remains unchanged. Cancellation accepts the same optional reason as customer cancellation.
- SHIPPING can become COMPLETED. An inventory-managed order consumes the exact reservation and corresponding physical units. Legacy orders without managed inventory apply no stock change.
- Repeating the same eligible terminal target succeeds and preserves the original timestamp, reason, audit and stock. Other source states conflict. Other target states are invalid commands.
- A failure leaves no committed order, inventory or audit change. Concurrent customer cancellation, administrator processing and stock adjustment preserve valid balances and produce at most one terminal application.
- After success, customer order tracking reflects the committed state. The administrator history identifies the actor, event time and prior/new state of each first administrator transition.

## Functional requirements

- **FR-01** Expose bounded, deterministic cross-customer listing with exact identifier, status and date filtering. The date range is inclusive from and exclusive to. Default to newest first, page zero, size 20, and cap size at 100.
- **FR-02** Show the historical order aggregate and narrow customer identity on detail. Source payment state and general updated time only where available from the Order domain.
- **FR-03** Expose the established cancellation and completion rules through an administrator operation. Reuse customer cancellation and internal completion semantics and preserve their transactional reservation accounting.
- **FR-04** Require a current JWT session and active administrator authority across all three routes. Use the authenticated admin's identity for audit. Deny guests, customers, expired or revoked sessions, and inactive accounts.
- **FR-05** Record successful first administrator transitions durably with the order and affected stock. Keep cancellation reason and the terminal event time on the existing order.
- **FR-06** Distinguish validation, media type, missing resource, authentication, authorization, and conflicts using repository error conventions.
- **FR-07** Keep customer Order, Cart, Checkout, Catalog and Inventory behavior compatible. Document the contract in the canonical API artifact.

## Non-functional requirements and constraints

Private reads use no-store and bounded queries. The list and its count use a consistent snapshot. Status mutation preserves the existing Order-before-Inventory lock order and changes only the target order and its owned allocations. No database or application deployment is part of development verification.

## Clarifications and assumptions

Existing Order validators and services establish legal cancellation/completion states, replay, legacy behavior and inventory effects. Administrator access to these terminal operations follows this feature's authorized processing scope. Paging, exact search, half-open date ranges and single-status filtering are implementation defaults. The first committed cancellation reason wins. The history covers successful first administrator transitions made through the feature.

## Open decisions and exclusions

Confirming an order, starting shipping, resolving FAILED and introducing payment gates require further business rules. Payment operations, refunds, returns, courier integration, notifications, frontend, Admin Customer Management, and Admin Sales Overview are outside this feature.

## Success criteria

- SC-01 List and detail meet the filter, pagination, snapshot and privacy scenarios for multiple customers and empty pages.
- SC-02 All three routes reject the unauthorized identity/session cases in FR-04.
- SC-03 A real database demonstrates exact stock changes, first-event replay, rollback and concurrent state safety.
- SC-04 The canonical API agrees with runtime behavior and the unrestricted regression suite passes.
