# Analyze and remediation

- HIGH resolved: payment settlement lacks an authoritative source. Use completed order value from stored payable_total and explicitly exclude settlement metrics.
- HIGH resolved: order totals would multiply when joined to items. Aggregate value at order grain, units at item grain, reconcile daily values to the headline.
- HIGH resolved: independent autocommit statements can straddle concurrent completion. Use one read-only repeatable-read transaction and test a commit between real statements.
- MEDIUM resolved: mutable Catalog names or null-ID name matching could make history misleading. Use latest qualifying snapshot and stable UUID groups, with a separate unlinked rollup and explicit current metadata.
- MEDIUM resolved: fractional VND cannot be represented by the current schema. Preserve exact integers, test rejection of unsupported fractional stored values and sums beyond floating-point precision.
- MEDIUM resolved: an unbounded timeline/rank risks excessive work. Limit UTC dates, rows and offsets, use database-side aggregation and verify query plan.

Re-analysis maps FR1–FR4 to T001/T002/T004, FR5 to T003/T004, and FR6 to T001. Full verification is T005. No actionable HIGH or CRITICAL design findings remain. Runtime tests and query-plan evidence remain pending.

Re-analysis after EXPLAIN: existing global terminal scans filtered nearly all of 180,000 synthetic rows in a narrow window. V36 adds partial time indexes only for those terminal events, and a compatibility test preserves previous migration history and data. There is no schema change to eligible orders or writes.

## Final review

Reviewed exact terminal/placement timestamp predicates, one-value-per-order aggregation, categorical and historical-name filters, current-session authorization via the existing bearer security chain, protected aggregate-only DTOs, and UTC day reconciliation. Verified three reporting statements and PostgreSQL aggregation/limit plans. A repeatable-read test committed real Order completion between statements and confirmed coherent pre-/post-commit reports. Final review caught the possibility of partially unavailable current stock; report null for that product and verify it against a disposable database with the balance removed under existing Inventory rules. The first full run stopped on a fixture that tried deleting a stocked balance. After using existing fixture helpers to clear the stock and remove the unused balance, all focused and full tests passed. No unresolved critical or high findings.
