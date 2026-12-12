# Proposed HTTP contract

| Endpoint | Result |
| --- | --- |
| `GET /api/me/payment-methods` | Existing method list adds `VNPAY` when enabled. |
| `POST /api/me/cart/checkout` | Existing request with `paymentMethodId` and `Idempotency-Key`, plus optional `pointsToUse` (integer VND, default 0). First successful COD checkout and matching COD replays return the original `201`, receipt body and order `Location`. Accepted VNPAY returns `202`, a payment session with its signed hosted `paymentUrl` in the body and its status URL as `Location`. Matching VNPAY replays return the same session and URL, using `202` while processing or `200` for `ORDER_CREATED`, `FAILED`, `EXPIRED`, or `RECOVERY_CREDITED`. See conflict and amount errors below. |
| `GET /api/me/checkout-payments/{paymentId}` | `200` for the buyer-owned payment session. Missing or another buyer's resource returns `404`. Polling reads persisted state. |
| `GET /api/payments/vnpay/ipn` | Public server callback for the standard VNPAY PAY profile. Verify the signed query parameters, terminal, reference and exact scaled amount. Respond with VNPAY’s HTTP 200 JSON acknowledgement as detailed below. |
| Configured `VNPAY_RETURN_URL` (browser GET) | Read-only return handling at the existing configured route. Verify the returned signature and correlate it for display. Resume the buyer status view via its authenticated endpoint. A return never applies an order or payment state transition. Resolve the configured route owner in the sandbox gate. |
| `POST /api/me/orders/{orderId}/cancel` | Require a nonblank reason. COD returns `204` on immediate cancellation (points used are credited back) or an eligible replay. VNPAY returns `202` with the open request, or `200` with the recorded `REFUNDED` request after approval. Rejection closes the previous request and a later eligible POST can start a new request. Ineligible state returns `409`. Missing or unowned orders return `404`. |
| `GET /api/me/orders/{orderId}` | Add `pointsUsedVnd`, `cashPayableVnd`, and for VNPAY orders the cancellation request and `creditedVnd`. An order with an open request remains `CONFIRMED`. |
| `GET /api/me/points` | `200` with `balanceVnd`. |
| `GET /api/me/points/ledger` | Paginated, newest first. Each entry has `type`, `amountVnd`, `balanceAfterVnd`, `orderId` or `paymentId` when applicable, `reason` and `createdAt`. Admin identity is not exposed. |
| `GET /api/admin/order-cancellation-requests` | Paginated requests, filterable by status, under existing admin order authorization. |
| `GET /api/admin/order-cancellation-requests/{requestId}` | Review details with order, buyer reason, decision, and credited amount. |
| `POST /api/admin/order-cancellation-requests/{requestId}/approve` | `200` with the `REFUNDED` request after cancelling the order, releasing inventory and crediting points in one transaction. The same decision returns the recorded request and never credits twice. |
| `POST /api/admin/order-cancellation-requests/{requestId}/reject` | `200` with the recorded rejection. Accept an optional rejection reason. Same decision returns the recorded request. |
| `PATCH /api/admin/orders/{orderId}/status` | Existing contract for COD. Direct cancellation of a VNPAY order returns `409`. Fulfillment advancement during an open cancellation request also returns `409`. |
| `GET /api/admin/users/{userId}/points` | `200` with `userId`, `balanceVnd` and a paginated `ledger` (`page` and `size` query parameters, `items`, `totalElements`, `totalPages`) including the acting `adminId`. `404` for an unknown user. |
| `POST /api/admin/users/{userId}/points/cash-out` | Body `{ "amountVnd": <positive integer>, "note": "..." }` with a required `Idempotency-Key`, for example the store and receiver. Deducts the amount and writes a `CASH_OUT` entry. Success and an exact repeat both return `200` with the recorded entry (`id`, `type`, signed `amountVnd`, `balanceAfterVnd`, `adminId`, `note`, `createdAt`). The key belongs to the acting admin. A missing or malformed key or body returns `400`, and a blank note, a note over 500 code points or a non-positive amount returns `422`. A different body with the same key returns `409`. A result below zero returns `409 INSUFFICIENT_POINTS`. |

## Admission and replay

- The idempotency key is scoped to the buyer across payment methods. Compare the normalized request, including address ID, payment method, normalized note and `pointsToUse`, before re-evaluating mutable cart and quote inputs. Same-key mismatches return `409` with the existing `CHECKOUT_KEY_CONFLICT` error. A concurrent matching submission resolves to the original committed result or its processing status, with no second execution.
- A new checkout using a cart line held by another active session returns `409` with `CHECKOUT_CART_HELD`. The entire attempt is rejected. The conflict is checked under the same cart lock for COD and VNPAY.
- `pointsToUse` that is negative, fractional or larger than the order total returns `422 POINTS_INVALID`. A value above the buyer's available balance returns `409 INSUFFICIENT_POINTS`. Neither commits a key claim, hold or session.
- A VNPAY cash payable (total minus points) outside the inclusive range of 5,000–50,000,000 VND or beyond the scaled wire field returns `422` with `VNPAY_AMOUNT_OUT_OF_RANGE` before session creation or resource holds. The error does not change COD amount validation. Rejected admissions have no committed key claim.
- Follow existing request validation for address, note, and idempotency header. Missing or null payment method ID is invalid. A missing, null, or whitespace-only buyer cancellation reason is invalid. Preserve the existing maximum of 500 Unicode code points after trimming, also for points reasons and notes. An omitted or null rejection reason means none. Explicitly blank rejection reasons are invalid. Conflicting review decisions return `409`. Use existing ProblemDetail conventions.

## Buyer payment status

Return `paymentId`, `status`, `totalVnd`, `pointsUsedVnd`, `amountVnd` (cash payable), `quotedAt`, and `expiresAt`. Include `paidAt` when verified, `creditedAt` and `creditedVnd` after a recovery credit, and `orderId`, `placedAt`, and receipt only for `ORDER_CREATED`. Include `redeemedAt` in order or receipt voucher details when a voucher was used. Return `paymentUrl` only for a payable `AWAITING_PAYMENT` session strictly before `expiresAt`. Provider identifiers and internal review notes stay internal.

| Status | Buyer meaning |
| --- | --- |
| `AWAITING_PAYMENT` | The buyer can pay before the deadline. Any points used are held. |
| `RECONCILING` | Payment outcome or capture time is being checked. The purchase and points are still held. |
| `PAYMENT_REVIEW` | The original payment remains under review after release of the checkout holds. Points were returned. This checkout cannot create an order. |
| `FAILED`, `EXPIRED` | The payment failed or expired with no capture. No order was created. Held points were returned. |
| `ORDER_CREATED` | The confirmed order and its receipt are available. |
| `RECOVERY_CREDITED` | The payment arrived too late or after release. No order was created. The captured amount was credited to the buyer's points and any held points were returned. |

At the deadline, withhold the hosted payment URL even if the expiry job has yet to persist a state change. Represent an expired but unresolved held session as `RECONCILING` to the buyer. Cancellation request status uses `REQUESTED`, `REJECTED`, or `REFUNDED`. An open request keeps the order confirmed and fulfillment paused. On approval the request is `REFUNDED` and the order status is `CANCELLED`.

Require `MANAGE_CHECKOUT` for buyer checkout, payment status and points reads, and `MANAGE_ORDER` for buyer order actions. Admin points endpoints use the existing admin customer-management authorization: the `ROLE_ADMIN` authority, as for `/api/admin/customers`. There is no admin permission name. Any other path under `/api/admin/users/{userId}/points/`, such as `adjust`, returns `404`. Apply owner checks on individual buyer resources and return `Cache-Control: private, no-store` for buyer checkout, payment, points and cancellation data, including errors.

## Provider-facing contract

- Return an HTTP 200 JSON object with string fields `RspCode` and `Message` on the standard IPN route. Use `00` after committed acceptance of new, authenticated, correlated evidence, including an accepted failure observation. Use `02` only for already accepted evidence. Use `01` for an unknown checkout reference, `04` for a scaled amount mismatch, `97` for a signature failure, and `99` for an unusable request, terminal/identity mismatch or failed processing. Failed validation leaves business state untouched. A callback acknowledgement is separate from the payment outcome. Confirm merchant compatibility with the durable inbox acknowledgement in the sandbox.
- Configure the merchant IPN address to the public HTTPS ngrok route. Keep the browser return and IPN distinct. Exchange provider parameters on the configured ReturnUrl for fixed, private display behavior. A malformed or unverified return shows a generic status lookup path and grants no checkout access. Omit raw signature and bank fields from app redirects, logs and buyer responses.
- Use signed JSON `querydr` for backend provider calls. The application never calls the VNPAY refund API. Publish `RECOVERY_CREDITED` or an order cancellation credit only after the local transaction commits.
