# Verification guide

Run the isolated sandbox feasibility gate before application workflow implementation. After implementation, use Java 25, Maven Wrapper and Docker for PostgreSQL tests. Automated tests use the project’s existing loopback JDK HttpServer pattern for provider stubs and Spring MVC slices for controller behavior. WireMock is an option only with separate dependency approval. They use fake credentials and never depend on external VNPAY. Run a separate manual acceptance pass through the integrated local app after the automated gate.

From the repository root, run `cd demo && bash mvnw verify`. Use focused suites during development and confirm Surefire and Failsafe discover the intended checkout, payment, points, order, inventory, and voucher tests. Run the full Maven gate before local demo acceptance. Use separate transactions and controlled barriers for races, a controllable clock for deadlines and retry schedules, and provider stubs that count `querydr` calls. Check committed state, ledger rows and provider calls as well as responses.

## Checkout admission and replay

| Case | Expected result |
| --- | --- |
| V01 COD success and historical replay | Creates one `PENDING` order with its existing reservation and receipt behavior. Replay pre-feature COD receipts at each supported version and check the original `201`, `Location`, and immutable body even after changes to the cart or order. A changed method on a historical COD key returns `409` without a provider call. A request with no `pointsToUse` matches the legacy fingerprint. |
| V02 COD and VNPAY with distinct keys on the same cart lines | Start both transactions and force each lock acquisition order. If VNPAY wins, COD returns `409 CHECKOUT_CART_HELD` even with surplus stock. If COD wins and consumes all eligible lines, VNPAY finds no eligible lines and creates no session. Verify one resource owner, no dangling claim, holds or points deduction after rejection, and no second order or payment. Include one held line among otherwise available lines and verify the whole checkout is rejected. |
| V03 Other checkout and voucher holds | Race two VNPAY sessions over the same lines. One wins and the other returns `409`. Race other eligible carts for the same stock or voucher capacity and verify held capacity counts once. After release, an eligible new checkout can claim those resources. |
| V04 Shared key across methods | Use the same key for COD then VNPAY and VNPAY then COD, both serially and concurrently with control over the winner. The accepted request owns the key and the changed payment method returns `409 CHECKOUT_KEY_CONFLICT`, even after a cart edit or session expiry. A changed address, note or `pointsToUse` also conflicts. A different buyer can independently use the same key. |
| V05 Concurrent same-payload replay | Race duplicate COD requests and capture the original receipt from both responses. Race duplicate VNPAY requests during admission and after signed URL issuance and after terminal outcomes. Verify one claim, one session, one merchant payment reference, one points debit and a stable signed URL. Assert `202` while processing and `200` for a resolved VNPAY replay with the original session ID. Force an admission rollback and verify the same key can be retried with no orphan rows. |
| V06 VNPAY amount boundaries | Stub valid cash payables at 5,000 and 50,000,000 VND and invalid ones just outside the range, including an amount larger than a signed 64-bit integer. Verify multiplication by 100 and the exact wire amount, including overflow and invalid fractional input cases. Test that shipping, voucher discount and points are applied before the check, so points that bring a payable under 5,000 are rejected for VNPAY. Invalid values return `422 VNPAY_AMOUNT_OUT_OF_RANGE` with no accepted claim, session, holds, points debit or scheduled payment work. Repeat a representative large total with COD to cover existing behavior. |

## Points checkout and wallet

| Case | Expected result |
| --- | --- |
| V21 Spending and holds | A 50,000 VND order with 10,000 points has a 40,000 VND cash payable. COD debits points at order creation with one `ORDER_SPEND` entry. VNPAY debits at admission and holds. A failed, expired or released checkout returns the points once as `HOLD_RELEASE`. A confirmed order keeps them spent. Points equal to the total with COD create a `PENDING` order with nothing due. The same with VNPAY returns `422 VNPAY_AMOUNT_OUT_OF_RANGE`. `pointsToUse` above the balance returns `409 INSUFFICIENT_POINTS`, and a negative, fractional or over-total value returns `422 POINTS_INVALID`, all with no side effects. |
| V21b Points races | Race two checkouts by one buyer that together exceed the balance. One succeeds and the other returns `409`. The balance never goes negative. Race a release against a confirmation and verify one outcome. Replays and worker restarts never write a second ledger entry for the same source. The ledger sums to the balance. |
| V22 Admin points | An authorized admin can view the balance and ledger. Cash-out writes `CASH_OUT` with the admin and note. A missing or blank note returns `422`. No endpoint can add points by hand, so `POST .../points/adjust` returns `404`. A result below zero returns `409 INSUFFICIENT_POINTS` with no change. The same idempotency key and body replays the recorded entry. A different body with the same key returns `409`. Unauthorized users get `403`. Race two cash-outs that together exceed the balance and verify one wins. A buyer sees only their own balance and ledger, without admin identity. |

## Payment, expiry, and recovery

| Case | Expected result |
| --- | --- |
| V07 On-time payment with active holds | A verified capture strictly before expiry creates one `CONFIRMED` order and an immutable receipt, including when the callback arrives after expiry or the buyer closes the browser. Use a delayed provider event to demonstrate the decision depends on verified `paidAt`. Assert `ORDER_CREATED`, one reservation conversion, one voucher redemption and the held points kept spent. |
| V08 Quote and event timestamps | Advance the clock across quote, capture, placement, redemption and credit events. Apply catalog, sale, and voucher eligibility changes during payment. Assert actual distinct event timestamps, quoted prices, and held voucher benefits. Verify validators and Flyway constraints accept valid distinct times and preserve legacy receipt and voucher data. Preserve edited or recreated cart lines, unrelated items and new voucher selections. |
| V09 Capture at or after deadline | Test both exactly at `expiresAt` and one instant after it with holds still active. The checkout returns no order, atomically releases all holds (returning held points) and credits the captured cash once. Polling shows `RECOVERY_CREDITED`. |
| V10 Capture discovered after hold release | Reconcile a pre-deadline capture discovered after release and a post-deadline capture after release, including after a newer checkout claims the original items. Each credits the captured cash with no order or hold reacquisition and no effect on the newer checkout. Duplicate evidence and worker restart produce one `PAYMENT_CREDIT`. |
| V11 Unknown timing | Receive matched capture success with no authoritative capture time and a response timestamp that appears before or after expiry. Keep holds and report `RECONCILING`. Verified capture-time evidence supplied while held selects the order or credit path. If timing remains unknown at the hold limit, release and credit the known capture while leaving `paidAt` unset. |
| V12 Terminal unpaid failure and expiry | Feed verified correlated terminal no-capture results for declined and expired payments. Assert `FAILED` or `EXPIRED` respectively, all hold types including points released together, and no order or credit. A local deadline alone only hides the hosted link and exposes `RECONCILING`. |
| V13 Pending, timeout, and unknown outcomes | Include pending, query 91, reversal or suspected debit, query timeout, and an unrecognized result code. Retain holds through the regular retry schedule, enforce backoff and attempt caps, and prove the final reconciliation runs before unresolved release. At the hold limit verify `PAYMENT_REVIEW`, atomic release and durable post-release scheduling. Verify hourly retries, daily review follow-up and eventual resolution as verified unpaid or a credit. |
| V14 Release race and restart | Race the final no-capture or unresolved hold-limit decision against IPN ingestion and a stale query. An eligible verified capture durably available to the release transaction takes the order path. If release commits first, capture takes the credit path. Simulate a crash before and after release and local order commit. Verify no partial hold conversion, second order, or lost or double credit. |
| V15 Provider replay, invalid evidence, and lost checkout response | Race duplicate IPNs and independent queries, including stale results after verified capture. Invalid signatures, mismatched partner, payment IDs, or amount, and browser redirect parameters cannot finalize. Lose the local checkout response before the buyer receives the signed URL. Retry the same key and verify the same reference and URL while payable. Return 00 only after durable IPN acceptance and 02 only for a durably accepted duplicate. A replay at or after expiry cannot republish the URL. |
| V16 Buyer status and access | Validate statuses and fields against the [HTTP contract](contracts/http-api.md#buyer-payment-status), including hosted URL disappearance at the deadline before the expiry job runs. Verify missing or unowned payment IDs return `404`, missing permission returns `403`, and payment and points responses and errors are private and non-cacheable. |

## Cancellation and points refund

| Case | Expected result |
| --- | --- |
| V17 COD cancellation and eligibility | A nonblank reason is required. For owned pending and confirmed COD orders, cancellation releases managed inventory once and credits `pointsUsedVnd` once as `ORDER_REFUND`. An order that used no points writes no ledger entry. Replays preserve the completed result without a second credit. Shipping, completed, and failed orders conflict. Confirm legacy orders and admin COD cancellation retain their established behavior. |
| V18 Review rejection and authorization | The authorized admin sees the buyer's reason. Rejection ends the pause with the order still confirmed and no credit. A later eligible request can start a new review. Another buyer and unauthorized admins cannot read or act on either review. Admin direct cancellation of VNPAY conflicts. |
| V19 Approval and fulfillment race | Race cancellation with shipping or completion and force both lock acquisition orders. The cancellation path pauses fulfillment when it wins, while an ineligible order rejects cancellation. Race approval with approval and with rejection. Verify a single accepted decision and a single credit, with conflicting decisions returning `409`. |
| V20 Approval credits points atomically | Approval of a paid VNPAY order sets the request `REFUNDED`, the order `CANCELLED`, releases inventory once and credits exactly `pointsUsedVnd + cashPayableVnd` in one transaction. Fail the transaction at each step and verify nothing partial commits and a retry applies it once. Verify no VNPAY call, the buyer's balance and ledger, and `creditedAt`. The fulfillment pause holds until approval or rejection. |

## VNPAY protocol tests

These extend the business cases above. See the [task mapping](tasks.md#validation-cases).

| ID | Layer and case | Expected result |
| --- | --- | --- |
| V23 | Unit and client component — signing and wire data | Verify known-answer PAY/return/IPN and ordered JSON signatures, spaces/encoding, empty-field positions, duplicate fields, rejection of altered amount/merchant/reference, exact scaled integer, UTC+07:00 conversion and strict date parsing with host timezone varied. Verify query uses the original PAY creation date and distinct request/response identifiers. |
| V24 | Controller slice — VNPAY IPN and ReturnUrl | Check GET-only public IPN, JSON codes 00/02/01/04/97/99, durability before acknowledgement and no state writes for invalid delivery or any browser return. Verify duplicate handling, safe redirects/display, and no sensitive callback data in buyer views. |
| V25 | Repository and service integration — provider identity, evidence and ledger | Prove unique merchant payment reference, payment identifier distinctions, ledger uniqueness per source, the non-negative balance check and lease recovery over actual Flyway PostgreSQL. Replay stale and conflicting observations under the documented locks. |
| V26 | System and end-to-end — hosted payment and late observation | Use a provider stub with signed PAY/IPN/query to exercise public routes, missing browser return, signed expiry/time equality, integrated replay and recovery credit. Verify state, reservations, points and receipt through the normal entry points. |
| V27 | Component and service integration — query failures | Simulate transport timeout, mismatched or missing response signature, duplicate response, and query API success carrying an unpaid state. Prove no order, premature release or double credit from ambiguous evidence. |

## Isolated sandbox feasibility

The owner approved the isolated feasibility run. Application workflow coding requires completed feasibility and separate owner approval. Use a disposable harness outside application code, a fresh sandbox-only payment reference, existing `.env.local` values, and the registered merchant’s sandbox test environment. Forward the configured HTTPS IPN route `/api/payments/vnpay/ipn` through ngrok to the local harness during preflight and to the backend on the configured development port during integrated acceptance. Keep credentials, bank payloads with sensitive data, full callback URLs and signatures out of evidence files and request logs. Use only the public official test cards. No production deployment or real money is involved. See [VNPAY demo test cards](https://sandbox.vnpayment.vn/apis/vnpay-demo/) and the [technical research](research.md). Refund is not tested against VNPAY.

| ID | Prerequisite and procedure | Required evidence |
| --- | --- | --- |
| G01 | Verify the 2.1.0 merchant profile, configured return route owner and HTTPS ngrok IPN registration. Generate a signed PAY URL locally using the registered merchant. Open it in a browser, and complete payment with the official successful NCB card. | Hosted checkout accepts the signature, expected payable amount and expiry. Record the effective merchant/channel amount limits, their source and tested boundaries appropriate for the demo, including whether amounts below 5,000 VND are rejected. |
| G02 | Observe browser return and server-to-server IPN over the tunnel. Verify merchant correlation and signature. Test normal and duplicate acknowledgements and a missing or tampered browser return. | Separate callback sources, working publicly registered route, signed GET or confirmed merchant-specific profile, documented acknowledgement behavior, and read-only return. Verify the tunnel survives for the scenario and preserve no secrets in logs. |
| G03 | Query the successful payment using signed `querydr`. Compare with IPN and delay receipt of a payment result. Check strict UTC+07 conversion and equality at expiry. | Verified identity and exact amount, original transaction number, meaningful paid state, and a documented and demonstrated authoritative signed `vnp_PayDate` from the IPN or the query. A missing or contradictory authoritative time remains a blocker. |
| G04 | Exercise a cancelled/failed NCB payment, unvisited or pending URL, and expired URL. Simulate network failure in the disposable harness or drop the response locally. | Document observed codes, safe distinctions between terminal no debit and unknown/money at risk, retry behavior, and that expiry and uncertain lookups cannot produce premature release or a premature points credit. |
| G05 | Review the evidence against the specification before beginning the application work. | Record pass, failure, blocked or not run for every gate. Obtain approval of the completed feasibility result before workflow coding. Obtain separate approval for any narrower limits or alternative. Manual Merchant Portal evidence is outside this approval. Hold feature implementation while a correctness blocker or unresolved approval remains. |

After the workflow is implemented, repeat G01–G04 through the local application and reconcile the result with PostgreSQL, job, ledger and HTTP evidence. Keep VNPAY disabled in the tracked configuration. Local demo acceptance requires a successful captured payment with valid time, a late-capture points credit and an approved VNPAY cancellation credited to points. Record actual runs separately from documentation findings.

## Current feasibility status

| Gate | Status |
| --- | --- |
| G01 | Passed on 2026-12-11. Signed URL accepted, 10,000 VND NCB payment completed, and an unpaid link expired with return code `15`. Amount boundaries (including whether amounts under 5,000 VND are rejected) remain untested. |
| G02 | Passed for first delivery on 2026-12-11. VNPAY delivered a signed IPN to the ngrok route and the return verified separately. Duplicate delivery, retry after a non-`00` reply and tampered-return cases remain untested. |
| G03 | Partial. The signed IPN carried `vnp_PayDate` (`20261211140714`, UTC+07:00), which satisfies the authoritative payment time requirement. `querydr` still returns unsigned code 99, so the fallback query and its time cannot be verified. VNPAY support must enable `querydr`. Delayed-delivery and expiry-equality cases remain untested. |
| G04 | Partial. The unsuccessful query demonstrated an ambiguous result, and a signed past-expiry URL reached an error page without a bank form. An authoritative expiry code and other terminal mappings were not established. |
| G05 | Blocked pending `querydr` access, the untested cases above and explicit owner approval. |

See the [sanitized observations and refund decision](research.md#observed-sandbox-results).

## Operator runbook

- **`PAYMENT_REVIEW`**: a session whose capture could not be classified before the hold limit (`checkout.payment.hold-limit`, default 60 minutes). Holds and held points were released, so the checkout cannot create an order. An operator compares the evidence rows (`checkout_payment_evidence`, newest first) with the VNPAY merchant portal. If money was captured, credit points manually through the admin points tools and record the decision in the review note. The `MANUAL_REVIEW_FOLLOW_UP` job re-checks daily until the session leaves review.
- **Backlog monitoring**: `SELECT job_type, count(*), min(due_at) FROM checkout_payment_jobs GROUP BY job_type` should show `min(due_at)` within a minute or two of now. Older due dates mean the worker is stopped (`checkout.payment.worker.enabled`) or failing. Sessions in `RECONCILING` past `hold_until` are the first thing to inspect.
- **Leased job recovery**: a job claimed by a crashed worker is picked up again once its lease (`checkout.payment-jobs.lease`, default 2 minutes) expires. No manual action is needed. Completion and rescheduling are conditional on the lease owner, so a late worker cannot overwrite a newer attempt.
- **Ledger versus balance**: the sum of the ledger must equal the stored balance for every user. Any row returned is an incident.

  ```sql
  SELECT u.id, u.points, COALESCE(SUM(l.amount), 0) AS ledger
  FROM users u LEFT JOIN point_ledger l ON l.user_id = u.id
  GROUP BY u.id, u.points HAVING u.points <> COALESCE(SUM(l.amount), 0);
  ```

- **Cancellation of paid orders**: a buyer request leaves the order `CONFIRMED` and pauses fulfillment. Approval cancels the order, releases stock once and credits `pointsUsedVnd + cashPayableVnd` to points as one `ORDER_REFUND`. The application never calls the VNPAY refund API; any cash-out is the separate admin cash-out action.

- **Client IP sent to VNPAY**: the payment URL carries the buyer's address from the servlet request. Behind a reverse proxy or ngrok, set `server.forward-headers-strategy=native` (and make sure only the trusted proxy can set `X-Forwarded-For`), otherwise VNPAY receives the proxy's address.

- **Callback flood protection**: `/api/payments/vnpay/**` answers `429` with `Retry-After` once one client address exceeds `checkout.payment.callback-rate-limit` requests per minute (default 600, `0` disables). It is an in-memory per-node limit; keep a proxy or gateway limit as the primary defense. VNPAY retries a refused IPN, so size the limit well above its normal rate.
- **Availability while payments are open**: catalog and cart availability subtract units held by open payment sessions, and checkout enforces the same holds under lock.
