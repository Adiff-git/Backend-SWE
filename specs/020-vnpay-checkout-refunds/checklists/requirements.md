# VNPAY checkout and points requirements review

The checkboxes are for plan review. Sandbox execution and implementation completion are tracked in the validation guide and task list.

- [ ] CHK001 The spec defines COD compatibility, the shared key scope (including `pointsToUse`), changed-payload conflicts, and whole-checkout rejection for active cart holds. [Spec](../spec.md#buyer-checkout)
- [ ] CHK002 Every priced item, voucher benefit and held points amount remains fixed while valid holds are active, and stock, voucher, points and cart holds have explicit owners and release rules. [Data model](../data-model.md#atomicity-and-locking)
- [ ] CHK003 The signed provider deadline and local cutoff are aligned. The requirements state what happens before, exactly at, and after the deadline, including late evidence and released holds. [Transitions](../data-model.md#checkout-transitions)
- [ ] CHK004 The requirements distinguish payment result, query result and IPN acknowledgement, and distinguish read-only ReturnUrl from the server callback. [HTTP contract](../contracts/http-api.md#provider-facing-contract)
- [ ] CHK005 Payment verification requirements cover signature, terminal, reference, provider number, exact scaled amount, transaction state, and authoritative time. [Research](../research.md#protocol-decisions)
- [ ] CHK006 The schedule defines hold retention, bounded retries, final reconciliation before release, and post-release operator follow-up. [Reconciliation schedule](../data-model.md#reconciliation-schedule)
- [ ] CHK007 Every refund and recovery is a local points credit. It is idempotent per source order or payment, atomic with the order or checkout transition, and never calls VNPAY. [Data model](../data-model.md#provider-evidence)
- [ ] CHK008 Points never go below 0. Debits lock the user row last in the lock order, and the ledger is append-only with a balance after each entry. [Data model](../data-model.md)
- [ ] CHK009 Admin cash-out requires a note and an idempotency key, records the acting admin, and cannot overdraw. No admin endpoint adds points. [HTTP contract](../contracts/http-api.md)
- [ ] CHK010 Separate business timestamps, stable locking, durable jobs, and order/hold transitions have explicit database and transaction requirements. [Data model](../data-model.md)
- [ ] CHK011 Environment names, disabled defaults, sandbox-only scope, tunnel registration and credential handling are documented. [Configuration](../plan.md#planned-configuration)
- [ ] CHK012 All seven changes, the validation cases, protocol tests, and the preflight gates are traceable to tasks. Implementation is gated on approval and feasibility evidence. [Tasks](../tasks.md)
- [ ] CHK013 The plan says which VNPAY capabilities are documented and which are unverified, and states that VNPAY refund is out of scope. [Research](../research.md#refund-decision)
