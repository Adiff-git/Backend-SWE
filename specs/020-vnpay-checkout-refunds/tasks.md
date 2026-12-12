# Tasks for VNPAY checkout, points wallet and cancellation

**Design inputs** — [Specification](spec.md), [implementation plan](plan.md), [data model](data-model.md), [HTTP contract](contracts/http-api.md), [provider research](research.md), and [validation guide](quickstart.md).

Done so far: T001–T006, T010–T014, T020–T025, T029, T032–T039 and T044. Not done: T007, T008 (partly), T015–T019 (flow coverage exists in the Vnpay*IT suites, but the dedicated concurrency races and contract tests are not written), T042 (needs a running backend), T043 (full verify, run at the end), and the human tasks T030, T040, T045 and T046. Reality check: the client IP sent to VNPAY is a fixed `127.0.0.1`.

## Phase 0 — Plan approval and pre-implementation sandbox feasibility

The owner approved this isolated run and, on 2026-12-11, its result: see the [feasibility evidence](research.md#observed-sandbox-results) and [G05](research.md#g05-owner-approval). The phase is closed. `querydr` stays blocked for the terminal, so the signed IPN is the authoritative payment-time source and `querydr` is a fallback once VNPAY enables it. Use a disposable harness outside application code. Keep terminal credentials and merchant URLs private. T005 blocks every subsequent phase. The points wallet (T011–T012) has no VNPAY dependency, so the owner may approve it to start earlier.

- [x] T001 Execute G01 in `specs/020-vnpay-checkout-refunds/quickstart.md#isolated-sandbox-feasibility`. Confirm the configured merchant profile, ReturnUrl owner and ngrok IPN registration. Generate signed PAY URL and complete a browser payment with the official NCB test card. Compare sandbox amount and expiry with the signed request, and probe the minimum amount.
- [x] T002 Execute G02 in `specs/020-vnpay-checkout-refunds/quickstart.md#isolated-sandbox-feasibility`. Verify received server IPN, documented acknowledgement including duplicates, and independent read-only browser return. Depends on T001.
- [x] T003 Execute G03 in `specs/020-vnpay-checkout-refunds/quickstart.md#isolated-sandbox-feasibility`. Obtain authoritative signed `vnp_PayDate` from the IPN or `querydr`, verify identity and amount, UTC+07:00 conversion and delayed delivery. Needs VNPAY support to enable `querydr` for the terminal. Depends on T001–T002.
- [x] T004 Execute G04 in `specs/020-vnpay-checkout-refunds/quickstart.md#isolated-sandbox-feasibility`. Record failed, pending, expired and ambiguous sandbox outcomes and distinguish verified no debit from uncertain outcomes. Depends on T002–T003.
- [x] T005 Review G01–G04 and record G05 in `specs/020-vnpay-checkout-refunds/research.md`. Mark observed capabilities and open blockers. Obtain explicit owner approval of completed feasibility before implementation and separate approval for any changes to limits or evidence mechanisms. Depends on T001–T004.

## Phase 1 — Setup

- [x] T006 Configure the nine existing VNPAY settings under `checkout.vnpay` in `demo/src/main/resources/application-local.properties` and mirror blank credentials in `.env.example`. Preserve `.env.local`, default to disabled, use separate sandbox configuration with a 30s timeout, and replace stale local settings for the former provider during implementation. Depends on T005.
- [ ] T007 [P] Document terminal callback registration, existing ReturnUrl ownership, redacted evidence and sandbox isolation in `specs/020-vnpay-checkout-refunds/quickstart.md` after the isolated gate. Record the verified protocol profile for downstream tasks. Depends on T005.
- [ ] T008 [P] Prepare shared provider stubs and a controllable clock for validation in `demo/src/test/java/com/example/demo/fixture/checkout/VnpayPaymentFixtures.java`. Reuse the existing loopback JDK HttpServer pattern and add independent fixture data, signed query call counters, and barrier/latch support for committed PostgreSQL races. Depends on T005.

## Phase 2 — Shared foundations

- [ ] T009 Add the checkout request registry and seed disabled unique `VNPAY` in `demo/src/main/resources/db/migration/V47__checkout_request_registry.sql` (V42/V43 stay unused so databases that already applied V44–V46 migrate in order; sessions are V48 and cancellation requests become V49). Enforce “Unique `(user_id, idempotency_key)` across all payment methods.” Store fingerprint version, method, normalized `pointsToUse` and result reference. Backfill existing COD claims with their receipt references and preserve COD ID 1, original fingerprints, receipt status, bodies and locations. Add claim persistence in `demo/src/main/java/com/example/demo/checkout/repository/CheckoutRequestRepository.java`. Depends on T006.
- [x] T010 Add sessions, evidence, temporary holds (including held points) and durable jobs in `demo/src/main/resources/db/migration/V48__checkout_payment_sessions.sql`. Enforce unique checkout request, optional unique local order, globally unique merchant `vnp_TxnRef`, and optional provider payment number unique per terminal. Persist exact scaled cash amount, points used, original PAY creation/expiry representations, the immutable signed inputs, optional paidAt and creditedAt, and active-only uniqueness for cart lines and single-use voucher entitlements. Store durable evidence and retry metadata with TIMESTAMPTZ. Depends on T009.
- [x] T011 Add the points wallet in `demo/src/main/resources/db/migration/V44__points_wallet.sql` with `users.points BIGINT NOT NULL DEFAULT 0 CHECK (points >= 0)` and the append-only `point_ledger` (types, signed amount, balance after, order and payment FKs, admin, reason, idempotency key, `createdAt`). Enforce the per-source uniqueness and the update/delete block in [the data model](data-model.md). Add `demo/src/main/java/com/example/demo/points/repository/PointLedgerRepository.java`. Depends on T006.
- [x] T012 [P] Implement `demo/src/main/java/com/example/demo/points/service/impl/PointWalletServiceImpl.java` with `debit`, `credit`, `holdRelease` and balance reads. Lock the user row, check the balance on debit, write the ledger entry, and make every call idempotent per source. Throw `INSUFFICIENT_POINTS` and never commit a negative balance. Document that the user row is the last lock. Depends on T011.
- [x] T013 [P] Add durable job persistence and worker leasing in `demo/src/main/java/com/example/demo/checkout/payment/repository/PaymentJobRepository.java` and `demo/src/main/java/com/example/demo/checkout/payment/service/impl/PaymentJobServiceImpl.java`. Support scheduled work, next run time, retry count, claimed jobs with expired lease recovery, and conditional result commits. Depends on T010.
- [x] T014 Verify fresh and upgraded PostgreSQL schemas in `demo/src/test/java/com/example/demo/checkout/repository/CheckoutFoundationCompatibilityIT.java` (V25). Check historical receipt/key backfill, preserved COD ID, migration compatibility, disabled VNPAY, uniqueness, the non-negative balance constraint, ledger immutability and rollback. Depends on T009–T011.

## Phase 3 — US1 Buyer checkout, points and late-capture credit

**Independent test** — COD places and replays one pending order, with or without points. A verified on-time VNPAY capture with active holds creates one confirmed order from the quote. A late capture credits the captured cash to points and creates no order. Cases V01–V16, V21 and V23–V27 verify this increment against a provider stub.

### Validation tests

- [ ] T015 [P] [US1] Write admission and replay API tests for V01, V04, V05 and V06 in `demo/src/test/java/com/example/demo/checkout/controller/CheckoutControllerIT.java`. Cover pre-feature receipt versions, same-key replays and changed method/address/note/points, buyer isolation, conflict and rollback, VNPAY amount boundaries after points, and COD compatibility. Depends on T008 and T014.
- [ ] T016 [P] [US1] Write PostgreSQL concurrency tests for V02–V05, V21b and V25 in `demo/src/test/java/com/example/demo/checkout/service/CheckoutConcurrencyIT.java`. Force both COD–VNPAY lock orders, race overlapping VNPAY lines, competing stock, voucher capacity or points, and race same-key matching and mismatching submissions. Assert committed outcomes, no orphan claim, hold or ledger entry. Depends on T008 and T014.
- [ ] T017 [P] [US1] Write payment flow tests for V07–V14 and V26 in `demo/src/test/java/com/example/demo/e2e/VnpayCheckoutFlowIT.java`. Cover on-time capture reported late, promotion and voucher changes, distinct timestamps, terminal no-capture results, deadline equality, capture after release, unknown timing, scheduled retries, and both outcomes of release/verification races with crash recovery. Depends on T008 and T014.
- [ ] T018 [P] [US1] Write V15–V16, V23–V24 and V27 contract/client tests in `demo/src/test/java/com/example/demo/checkout/controller/VnpayPaymentControllerIT.java` and `demo/src/test/java/com/example/demo/checkout/payment/VnpayClientTest.java`. Verify encoding, signatures, exact wire formats, deadline hiding, GET callback and acknowledgements, read-only return, ownership, lost checkout responses, and ambiguous query results. Depends on T008 and T014.
- [ ] T019 [P] [US1] Write points checkout tests for V21 in `demo/src/test/java/com/example/demo/points/PointsCheckoutIT.java`. Cover COD and VNPAY spending, the 50,000 − 10,000 example, full cover with COD, rejection with VNPAY, insufficient and invalid values, release on failure, expiry and hold limit, and the late-capture credit with held points returned. Depends on T008 and T014.

### Implementation

- [x] T020 [P] [US1] Implement PAY URL and callback canonicalizers plus signed JSON `querydr` transport in `demo/src/main/java/com/example/demo/checkout/payment/VnpayClient.java`. Use JDK HMAC-SHA512, exact form and pipe-delimited layouts, constant-time verification, per-operation correlation, strict UTC+07:00 time parsing and fresh read-only query IDs. Keep HTTP outside transactions. Do not implement the refund command. Depends on T006 and T018.
- [ ] T021 [US1] Route checkout through the shared key claim in `demo/src/main/java/com/example/demo/checkout/service/impl/CheckoutServiceImpl.java`, normalize and compare requests (including `pointsToUse`) in `demo/src/main/java/com/example/demo/checkout/validator/CheckoutValidator.java`, and resolve both legacy COD and VNPAY results. Claim before branching by stable method code, use a fresh committed read after contention, return `409 CHECKOUT_KEY_CONFLICT` for changed requests, and commit claims atomically with accepted results. Depends on T009, T015 and T016.
- [x] T022 [P] [US1] Add shared cart-line hold checks and revision-aware consumption in `demo/src/main/java/com/example/demo/cart/service/impl/CartCheckoutServiceImpl.java`. Count and convert stock and voucher holds through owning services in `demo/src/main/java/com/example/demo/inventory/service/impl/InventoryServiceImpl.java` and `demo/src/main/java/com/example/demo/voucher/service/impl/VoucherServiceImpl.java`. Follow cart → payment session → variant locks in stable order → existing voucher lock order → user row. Apply active line ownership before stock-based skips. Keep edited and recreated rows and unrelated items, and clear a selected voucher only if it is the consumed entitlement. Depends on T010, T016 and T017.
- [x] T023 [US1] Implement COD and VNPAY admission in `demo/src/main/java/com/example/demo/checkout/service/impl/CheckoutServiceImpl.java` and `demo/src/main/java/com/example/demo/checkout/payment/service/impl/CheckoutPaymentServiceImpl.java`. Under the existing cart lock reject the whole request on any eligible line held by another session with `409 CHECKOUT_CART_HELD`. Validate `pointsToUse` (`422 POINTS_INVALID`, `409 INSUFFICIENT_POINTS`). Validate the VNPAY cash payable as an integer from 5,000 to 50,000,000 VND inclusive and return `422 VNPAY_AMOUNT_OUT_OF_RANGE` before sessions or holds. Validate exact x100 wire amount. Debit points through `PointWalletService` in the admission transaction. Align the local deadline with signed vnp_ExpireDate at whole seconds and commit the quote, holds, stable vnp_TxnRef, signed URL material and scheduled reconciliation before returning. Roll back rejected claims. Depends on T012, T020–T022. Implemented through `CheckoutService.place`, which returns a receipt or a `PaymentSessionView`. The PAY URL uses the fixed address `127.0.0.1` until the controller passes the browser address (T029).
- [x] T024 [P] [US1] Update order creation, voucher conversion, and timestamp validators in `demo/src/main/java/com/example/demo/order/service/impl/OrderCreationServiceImpl.java`, `demo/src/main/java/com/example/demo/order/validator/OrderValidator.java`, and `demo/src/main/resources/db/migration/V45__order_points_and_event_times.sql`. Allow direct `CONFIRMED` creation for verified VNPAY. Add `pointsUsedVnd` and `cashPayableVnd` with the check `totalVnd = pointsUsedVnd + cashPayableVnd`. Preserve priced and reserved voucher terms. Enforce “pricing precedes or equals placement and that redemption occurs at or after placement when present.” Retain the grant’s actual redemption/consumption time, monetary checks and buyer/order links. Keep `quotedAt`, `expiresAt`, `paidAt`, `placedAt`, `redeemedAt`, and `creditedAt` tied to their respective events. Depends on T010, T011, T017 and T022.
- [x] T025 [US1] Add a receipt version in `demo/src/main/java/com/example/demo/checkout/converter/CheckoutConverter.java` and `demo/src/main/resources/db/migration/V46__checkout_receipt_points.sql` for confirmed VNPAY orders and for COD orders that use points. Include points used and cash payable. Remove the receipt-creation/placement timestamp equality rule while preserving receipt ownership and snapshot checks. COD without points keeps its existing version, and v1–v4 decoding and exact replay stay compatible. Depends on T015 and T024.
- [ ] T026 [P] [US1] Implement signed GET IPN evidence ingestion and direct signed query correlation in `demo/src/main/java/com/example/demo/checkout/payment/service/impl/VnpayEvidenceServiceImpl.java` and `demo/src/main/java/com/example/demo/checkout/payment/controller/VnpayIpnController.java`. Return HTTP 200 with the documented JSON codes after durable acceptance or rejection; deduplicate matched observations and keep payment, response, and acknowledgement statuses separate. Use verified vnp_PayDate and never trust return parameters to mutate state. Depends on T013, T018, T020 and T023.
- [ ] T027 [US1] Implement the checkout reconciliation scheduler in `demo/src/main/java/com/example/demo/checkout/payment/service/impl/PaymentReconciliationServiceImpl.java`. Schedule expiry at 15 minutes and a 60-minute hold limit by default, with 30-second doubling backoff capped at five minutes and 16 regular held queries. Start the final check one minute before the hold limit or resume it after downtime. Persist its outcome and recheck accepted evidence under lock before release. After unresolved release, query hourly for up to 24 attempts, then schedule daily manual review until resolved. Depends on T013, T017 and T026.
- [ ] T028 [US1] Apply payment decisions in one locked transaction in `demo/src/main/java/com/example/demo/checkout/payment/service/impl/CheckoutPaymentServiceImpl.java`. Verify `paidAt < expiresAt` and all holds active before committing order, stock reservation and voucher conversion, cart cleanup and receipt. Release all holds and held points for reconciled terminal no capture, or release and persist `PAYMENT_REVIEW` at the unresolved hold limit. Capture at or after expiry, discovered after release, or confirmed without authoritative timing at the hold limit releases holds and credits the captured cash through `PointWalletService`, moving to `RECOVERY_CREDITED` without an order. Never reactivate released holds. Prevent stale evidence from regressing state. Depends on T012, T022–T027.
- [x] T029 [US1] Expose checkout, method listing, buyer session status and buyer points (`GET /api/me/points`, `/api/me/points/ledger`) through `demo/src/main/java/com/example/demo/checkout/controller/CheckoutController.java`, `demo/src/main/java/com/example/demo/checkout/payment/controller/CheckoutPaymentController.java` and `demo/src/main/java/com/example/demo/points/controller/PointsController.java`. Apply `MANAGE_CHECKOUT`, ownership, the exact `201/202/200` replay contract, `Location`, ProblemDetail responses and private no-store headers, including errors. Hide `paymentUrl` at `expiresAt` even when the worker has yet to transition state. Support the fixed verified read-only return using the existing route owner and add scoped IPN access in `demo/src/main/java/com/example/demo/auth/config/AuthSecurityConfiguration.java`. Depends on T018, T019 and T028.
- [ ] T030 [US1] Hand off frontend checkout integration using `specs/020-vnpay-checkout-refunds/contracts/http-api.md`. Track work in the consuming frontend for method selection, points entry, hosted payment redirect, read-only return navigation, polling, deadline behavior, reconciliation, the late-capture credit state and the buyer balance and ledger. Exercise the buyer flow against stubbed or sandbox responses. Depends on T029.
- [ ] T031 [US1] Run focused checkout, payment, points, cart, inventory and voucher suites including V21 and V23–V27 using `demo/pom.xml` and verify the US1 acceptance criteria in `specs/020-vnpay-checkout-refunds/quickstart.md`. Record failures, test discovery and supporting commit/rollback evidence. Depends on T015–T030.

## Phase 4 — US2 Buyer cancellation, admin review, and points refund

**Independent test** — With fixture COD and verified paid VNPAY orders, confirm immediate COD cancellation with points returned, rejection that reopens VNPAY fulfillment, and approved cancellation that releases stock and credits points in one transaction. Admin cash-out works with a mandatory note. No provider stub is needed. Cases V17–V20 and V22 verify this increment.

### Validation tests

- [x] T032 [P] [US2] Write buyer and admin API, RBAC and ownership tests for V17–V18 in `demo/src/test/java/com/example/demo/order/controller/OrderControllerIT.java` and `demo/src/test/java/com/example/demo/order/controller/admin/AdminOrderApiIT.java`. Cover reason validation, eligibility, replay, rejection and a later new request, legacy and admin COD behavior, points returned on COD cancellation, and direct VNPAY cancellation conflict. Depends on T008 and T014.
- [x] T033 [P] [US2] Write real-transaction tests for V19–V20 in `demo/src/test/java/com/example/demo/e2e/VnpayCancellationFlowIT.java`. Race fulfillment and review, concurrent approvals and conflicting decisions. Assert one credit of `pointsUsedVnd + cashPayableVnd`, one inventory release, and nothing partial after a failure injected at each step of the approval transaction. Verify `creditedAt` and local cancellation timestamps for V08. Depends on T008 and T014.
- [x] T034 [P] [US2] Write admin points tests for V22 in `demo/src/test/java/com/example/demo/points/AdminPointsIT.java`. Cover view, cash-out, mandatory note, overdraw rejection, idempotency keys, concurrent cash-outs, authorization, and the buyer's view without admin identity. Depends on T012 and T014.

### Implementation

- [x] T035 [US2] Add cancellation request persistence in `demo/src/main/resources/db/migration/V49__cancellation_requests.sql` and `demo/src/main/java/com/example/demo/order/repository/OrderCancellationRequestRepository.java`. Enforce “at most one open request per order.” Persist owner, required buyer reason, decision actor/time, optional rejection reason, request state (`REQUESTED`, `REJECTED`, `REFUNDED`), and on `REFUNDED` the ledger entry and credited amount. Depends on T011, T025 and T032–T033.
- [x] T036 [US2] Implement the buyer cancellation workflow and common fulfillment guard in `demo/src/main/java/com/example/demo/order/service/impl/OrderServiceImpl.java` and `demo/src/main/java/com/example/demo/order/service/impl/OrderCompletionServiceImpl.java`. Recheck ownership and eligible `PENDING` or `CONFIRMED` status under the order lock. Keep immediate COD cancellation and credit used points in the same transaction. Create or replay the one open VNPAY request with the order still confirmed, and enforce the guard at every applicable shipping and completion transition. Depends on T012 and T035.
- [x] T037 [US2] Implement admin list, detail and decision logic in `demo/src/main/java/com/example/demo/order/service/impl/AdminOrderService.java` and `demo/src/main/java/com/example/demo/order/service/impl/OrderCancellationServiceImpl.java`. Use the same order lock, audit the decision, lift the pause on rejection, replay same decisions and return `409` for conflicts or direct VNPAY cancellation. On approval, in one transaction, set the request `REFUNDED`, cancel the order, release stock once, credit `pointsUsedVnd + cashPayableVnd` as `ORDER_REFUND` through `PointWalletService` and record `creditedAt`. Preserve admin COD validation. Depends on T036.
- [x] T038 [US2] Expose buyer cancellation progress and admin queue, detail, approve, and reject through `demo/src/main/java/com/example/demo/order/controller/OrderController.java`, `demo/src/main/java/com/example/demo/order/controller/admin/AdminOrderController.java` and `demo/src/main/java/com/example/demo/common/security/CatalogSecurityConfiguration.java`. Enforce buyer and admin permissions and ownership, private no-store responses, status mappings, nonblank buyer reasons and the 500-code-point maximum, plus the omitted/null/blank rejection semantics. Add `pointsUsedVnd`, `cashPayableVnd` and `creditedVnd` to the order response. Depends on T032 and T037.
- [x] T039 [US2] Implement the admin points endpoints in `demo/src/main/java/com/example/demo/points/controller/AdminPointsController.java` and `demo/src/main/java/com/example/demo/points/service/impl/AdminPointsServiceImpl.java`: view with ledger and `cash-out`, with a required `Idempotency-Key`, mandatory note up to 500 code points, the acting admin on the ledger entry and no overdraw. Use the existing admin customer-management permission, confirming its name in code. Depends on T012, T034.
- [ ] T040 [US2] Hand off frontend integration using `specs/020-vnpay-checkout-refunds/contracts/http-api.md`. Track buyer eligibility, required reason entry and progress, the admin cancellation queue, details and decisions, and the admin points view and cash-out screens in the consuming frontend. Verify the flows against the backend contract. Depends on T038 and T039.
- [ ] T041 [US2] Run focused order, points, inventory and payment suites using `demo/pom.xml` and verify the US2 acceptance criteria in `specs/020-vnpay-checkout-refunds/quickstart.md`. Include COD regressions, both lock orders, idempotent approvals, and exact committed inventory, ledger and audit changes. Depends on T032–T040.

## Phase 5 — Integration and local sandbox acceptance

- [ ] T042 [P] Refresh `docs/openapi.json` from the running backend and compare it to `specs/020-vnpay-checkout-refunds/contracts/http-api.md`, including statuses, security, replay and error bodies. Depends on T029, T038 and T039.
- [ ] T043 Run `cd demo && bash mvnw verify` using `demo/pom.xml`. Confirm actual Surefire and Failsafe discovery of the mapped V01–V27 suites. Review PostgreSQL migration and concurrency evidence and record any blocked checks in the release evidence accompanying `specs/020-vnpay-checkout-refunds/quickstart.md`. Depends on T031, T041 and T042.
- [x] T044 [P] Document operator ownership and evidence needed for `PAYMENT_REVIEW`, manual follow-up, backlog monitoring, leased job recovery, and a ledger-versus-balance reconciliation check (sum of entries equals `users.points`) in `specs/020-vnpay-checkout-refunds/quickstart.md`. Verify the underlying scheduled work is recoverable across restarts. Depends on T027, T028 and T037.
- [ ] T045 Repeat G01–G04 through the implemented local application and record the observed outcomes in `specs/020-vnpay-checkout-refunds/quickstart.md#isolated-sandbox-feasibility`. Verify one confirmed order, reconciliation without browser return, a late-capture points credit, an approved cancellation credited to points with one stock release, and no duplicate credit. Depends on T005 and T043–T044.
- [ ] T046 Review acceptance and gate evidence with the project owner using `specs/020-vnpay-checkout-refunds/plan.md`. Keep the tracked default disabled and enable only the authorized local sandbox demo after frontend acceptance. Depends on T045.

## Dependency and delivery order

Complete owner approval and the isolated sandbox gate before setup, except that the points wallet (T011–T012, T034, T039) does not depend on VNPAY and can be built earlier with the owner's approval. Setup supplies configuration, merchant prerequisites, and test fixtures. The shared schemas and job interfaces precede the affected checkout work. Author the mapped tests before each story’s implementation and confirm that newly introduced scenarios fail at the intended boundary. Start the US2 test work once T008 and T014 are ready. US2 uses `PointWalletService` from Phase 2 and the order fields from US1. Use the explicit dependencies to allow work on disjoint files. US1 is a sandbox MVP that includes the late-capture credit. Local demo acceptance requires both stories and every sandbox gate. Production enablement is outside scope.

| Parallel opportunity | Prerequisites |
| --- | --- |
| T007 merchant evidence documentation and T008 test fixtures alongside T006 configuration | T005 passed |
| T012 wallet service while job persistence (T013) proceeds | T011 for T012, T010 for T013 |
| T015–T019 checkout tests and T032–T034 cancellation and points tests | T008 and T014 (T012 for T034) |
| T020 provider client, T024 order fields, T025 receipt version and T026 payment evidence | Satisfy each task's explicit dependencies. Their implementation files are separate. |
| T042 OpenAPI refresh and T044 operator workflow documentation | Satisfy each task's explicit dependencies. |

## Traceability

### Seven changes

| Change | Design and implementation tasks | Validation |
| --- | --- | --- |
| A01 Shared cart hold enforcement | T010, T022–T023, T028–T029 | V02–V03, V10, V14 |
| A02 Shared idempotency and legacy COD replay | T009, T014, T021, T023, T025, T029 | V01, V04–V05 |
| A03 Checkout expiry, reconciliation and post-release recovery credit | T006, T010, T013, T020, T023, T026–T029, T044 | V07, V09–V16, V23–V27, G01–G04 |
| A04 Credit refunds to points atomically, replacing VNPAY refund | T011–T012, T028, T036–T038 | V09–V10, V17, V19–V20 |
| A05 Validate the final VNPAY cash payable amount | T023, T029 | V06 |
| A06 Separate business timestamps and preserve the quote and reserved voucher | T010, T024–T028, T037 | V07–V11, V20, V23, G03 |
| A07 Points wallet, part payment and admin cash-out | T011–T012, T023, T029, T034, T039 | V21, V21b, V22 |

### Validation cases

Every case is included in the full test gate T043. The table identifies the tasks that add coverage for each case in the validation guide.

| ID | Validation case | Test task |
| --- | --- | --- |
| V01 | COD success and historical replay | T014, T015 |
| V02 | COD and VNPAY with distinct keys on the same cart lines | T016 |
| V03 | Other checkout and voucher holds | T016 |
| V04 | Shared key across methods | T015, T016 |
| V05 | Concurrent same-payload replay | T015, T016 |
| V06 | VNPAY amount boundaries | T015 |
| V07 | On-time payment with active holds | T017 |
| V08 | Quote and event timestamps | T017, T033 |
| V09 | Capture at or after deadline | T017, T019 |
| V10 | Capture discovered after hold release | T017, T019 |
| V11 | Unknown timing | T017 |
| V12 | Terminal unpaid failure and expiry | T017 |
| V13 | Pending, timeout, and unknown outcomes | T017 |
| V14 | Release race and restart | T017 |
| V15 | Provider replay, invalid evidence, and lost checkout response | T018 |
| V16 | Buyer status and access | T018 |
| V17 | COD cancellation and eligibility | T032 |
| V18 | Review rejection and authorization | T032 |
| V19 | Approval and fulfillment race | T033 |
| V20 | Approval credits points atomically | T033 |
| V21 | Points spending and holds | T019 |
| V21b | Points races | T016, T019 |
| V22 | Admin points | T034 |
| V23 | Signing and wire data | T018 |
| V24 | VNPAY IPN and ReturnUrl | T018 |
| V25 | Provider identity, evidence and ledger | T014, T016 |
| V26 | Hosted payment and late observation | T017 |
| V27 | Query failures | T018 |

### Sandbox feasibility gates

| ID | Preflight task | Integrated acceptance |
| --- | --- | --- |
| G01 | T001 — Signed PAY URL and official NCB browser payment | T045 |
| G02 | T002 — Authenticated ngrok IPN and read-only return | T045 |
| G03 | T003 — Signed transaction data and authoritative payment time | T045 |
| G04 | T004 — Pending, failed, expired and ambiguous outcomes | T045 |
| G05 | T005 — Evidence review, blockers and owner decision before implementation | T046 |
