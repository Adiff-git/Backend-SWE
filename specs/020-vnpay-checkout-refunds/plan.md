# Implementation plan for VNPAY checkout, points wallet and cancellation

**Scope** — COD and VNPAY Payment Gateway 2.1.0 in the local Backend-SWE application, with a points wallet used for part payment and for all refunds. The browser uses VNPAY Sandbox and the merchant callback uses public HTTPS through ngrok. Production deployment is outside this plan. See the [specification](spec.md).

## Technical context and constitution check

Reuse Java 25, Spring Boot 4.1.2, Spring MVC, Maven, PostgreSQL and Flyway in `demo`. Keep orchestration in domain services with owning service interfaces and acyclic dependencies. Use existing Spring HTTP, JDK HMAC, JWT/RBAC, ownership checks, ProblemDetail, UTC audit times and additive migrations. Provider requests run outside database transactions. Use PostgreSQL integration tests and controlled-clock races for concurrency and provider stubs for failure injection. Follow the constitution’s risk-based verification gates.

The current application implements COD checkout, versioned receipts, stock reservations, voucher redemption, cart cleanup and order cancellation. Shared online payment sessions, holds, provider callbacks, the points wallet and VNPAY cancellation review remain planned work.

## Sequence

1. **Prove sandbox feasibility and obtain implementation approval.** Before application workflow changes, run [G01–G04](quickstart.md#isolated-sandbox-feasibility) in an isolated, disposable harness on a dedicated test transaction using the existing merchant credentials. Exercise signed PAY, browser success and failure, registered HTTPS IPN, return handling, and signed query with payment time. Document behavior and blockers. Proceed to application integration only after feasibility is complete and the owner explicitly approves the result or an amended plan. VNPAY refund is not part of feasibility. [Provider research](research.md)
2. **Share checkout admission and prepare persistence.** Backfill unified checkout keys with unique `(user_id, idempotency_key)`, preserving COD receipt history and fingerprints. Claim the key atomically before branching. Check active cart ownership while holding the existing cart lock for both methods before stock skips. Persist payment sessions, temporary holds and durable provider evidence/job state through additive Flyway migrations. Seed disabled `VNPAY` by stable code. Keep existing stock/voucher lock order and checkout rollback behavior.
3. **Add the points wallet.** Add `users.points` and the append-only `point_ledger` in one migration. Provide a `PointWalletService` that debits, credits and holds points idempotently per source, locks the user row last in the lock order and rejects a negative balance. Add buyer balance and ledger reads and the admin view and cash-out endpoints.
4. **Admit VNPAY, sign, and redirect.** Freeze the quote and validate the cash payable (after points) as exact integer VND within the project range of 5,000–50,000,000 VND and the scaled wire field before holds or session creation. Issue one unique merchant reference and sign the PAY URL locally. Commit the session, holds including points, original PAY request data and scheduled work before returning the URL. Align local expiry with signed `vnp_ExpireDate`. Use the existing `VNPAY_RETURN_URL` for read-only display and authenticated status resumption. Register the configured `VNPAY_IPN_URL` for the merchant via ngrok. Confirm route ownership, callback profile and account/channel limits in the preflight.
5. **Verify, reconcile, and finalize.** Authenticate and correlate HTTPS IPN GETs before durable acknowledgement. Use signed `querydr` from the scheduler and converge both evidence sources under the same cart/payment/stock/voucher/points lock order. Use verified `vnp_PayDate` as the payment event time. Create one confirmed order with the original active holds only for on-time capture. Release holds, including points, for verified terminal no-capture outcomes or after the reconciled maximum hold duration. For a late or post-release capture, credit the captured cash to the buyer's points in the same transition and create no order. Preserve every [checkout state and reconciliation schedule](data-model.md#reconciliation-schedule), the frozen prices and voucher benefits, and the distinct business timestamps. Add a confirmed receipt version with historic replay coverage.
6. **Review cancellations and credit points.** Preserve COD cancellation and ownership/eligibility checks, and credit used points on COD cancellation. For VNPAY, serialize review, fulfillment and cancellation under the order lock. Admin approval, in one transaction, cancels the order, releases reservations once and credits points equal to the cash captured plus points used. Rejection lifts the fulfillment pause. No provider call is part of cancellation.
7. **Integrate and verify.** Own the API and OpenAPI in this repo. Coordinate hosted redirect, points entry at checkout, buyer status, cancellation progress, balance and ledger views, and admin review and points UI in the consuming frontend. Run focused suites, PostgreSQL race tests and full Maven verification. Repeat sandbox acceptance through the feature after implementation. Verify no-store, safe logs, registered IPN, restart recoverability and operator ownership. Keep VNPAY disabled by default.

## Planned configuration

Reuse the nine names already present in the ignored `.env.local`. Bind them under `checkout.vnpay` in the local Spring profile during implementation and mirror placeholders in `.env.example`. Credentials and terminal-specific URLs stay external. Validate config at feature enablement, including the selected profile and expected HTTPS sandbox endpoints. The points wallet needs no configuration.

| Environment variable | Purpose |
| --- | --- |
| `VNPAY_ENABLED` | Default `false`. Opt into the local sandbox after acceptance. |
| `VNPAY_VERSION` | `2.1.0`. |
| `VNPAY_TMN_CODE`, `VNPAY_HASH_SECRET` | Existing sandbox terminal and HMAC secret. Leave tracked defaults empty. |
| `VNPAY_PAYMENT_URL` | HTTPS sandbox browser endpoint `/paymentv2/vpcpay.html`. |
| `VNPAY_API_URL` | HTTPS sandbox JSON endpoint `/merchant_webapi/api/transaction`, used for `querydr` only. |
| `VNPAY_RETURN_URL` | Existing buyer-facing return address. Confirm handler and reachability without replacing the value. |
| `VNPAY_IPN_URL` | Existing registered HTTPS ngrok endpoint forwarding to `/api/payments/vnpay/ipn`. |
| `VNPAY_REQUEST_TIMEOUT` | Existing `30s` starting point for JSON calls, configurable within the scheduled reconciliation budget. |

Keep sandbox and any future production configuration separate. The isolated phase uses local settings only. This planning revision does not edit runtime configuration.

## Artifacts

- [Provider research and blockers](research.md)
- [Data model and reconciliation schedules](data-model.md)
- [HTTP contract](contracts/http-api.md)
- [Verification guide](quickstart.md)
- [Dependency-ordered tasks](tasks.md)
- [Requirements checklist](checklists/requirements.md)
