# Verification

From demo, run `UV_NO_SYNC=true bash ./mvnw clean verify`. Use an active Admin bearer JWT on a disposable backend to GET /api/admin/sales/overview?from=2026-11-01T00:00:00Z&to=2026-12-01T00:00:00Z&size=10. Verify UTC zero buckets and completed-value reconciliation. Use a customer JWT to verify 403. Review PostgreSQL EXPLAIN and query-count evidence before closeout.
