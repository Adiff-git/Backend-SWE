# Implementation plan

Baseline 352cb81 contains Admin Catalog V31 and Admin Inventory V32. Maven module demo uses Java 25, Spring MVC/Security, Spring Data JPA, PostgreSQL/Flyway and Surefire/Failsafe. Constitution checks before and after design cover domain-first packages, no new dependencies, additive migration, private routes, current identity, narrow transactions and real committed-state tests.

Use the existing admin security chain with explicit methods and derive actor using CurrentUserIdProvider. Use a narrow admin request reader for bounded query and status command validation. Use a projected page query and matching count in a read-only REPEATABLE READ snapshot. Use owned detail mapping after resolving the customer from the selected order; omit live image URL hydration. Add audit history query confined to selected order.

For mutation set the existing transaction lock timeout and acquire a row lock by admin-selected ID in READ COMMITTED. Call existing owner-scoped cancellation or completion with the stored owner in the same transaction. Reentrant lock acquisition is on the same row and precedes sorted balance/allocation locks. Capture the persisted transition time and insert one audit event only for changes. Failure rolls back Order, Inventory and audit. Preserve customer endpoints and existing behavior.
