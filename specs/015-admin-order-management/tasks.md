# Development tasks

- [X] T001 Add V33 audit and placement index in demo/src/main/resources/db/migration. AdminOrderMigrationIT verifies a V32 upgrade preserves orders, balances, reservations and prior Flyway history.
- [X] T002 Implement filtered list and snapshot detail in the order controller, repository and service (T001). AdminOrderRequestReaderTest and AdminOrderApiIT verify limits, filters, pagination, tie-breaking and snapshots. Review the fixed-query projection and detail reads.
- [X] T003 Add terminal status orchestration and explicit JWT route security in the order and common/security packages (T001). AdminOrderApiIT and AdminOrderProcessingIT verify current-session access, domain conflicts, first-transition audit, lock ordering and stock effects.
- [X] T004 Update docs/openapi.json (T002–T003). Validate local references and compare paths, status codes, payloads and bearer policy with AdminOrderApiIT.
- [X] T005 Cover validation, HTTP/session security, real PostgreSQL races and commit rollback under demo/src/test (T002–T003). Run both Maven test phases against the Feature 3 classes. The final focused run passed 19 Surefire and 8 Failsafe tests.
- [X] T006 Run unrestricted clean verify from demo, reconcile test report counts and review all changed source, migrations and contracts (T004–T005). Record evidence in closeout.
