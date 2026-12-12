# VNPAY checkout, points wallet and cancellation

Refunds are paid back as store points, never through the VNPAY refund API. A customer who wants cash collects it at a store, where an admin deducts the points. VNPAY is used only to take payment.

## Buyer checkout

- The buyer chooses COD or VNPAY Payment Gateway 2.1.0 from the available payment methods. Successful COD checkout creates a `PENDING` order immediately.
- Both methods acquire the same cart lock. A checkout that includes a cart item held by another active checkout returns `409 Conflict`, even if more stock is available. A rejected checkout leaves the other session and its holds intact.
- A buyer's checkout idempotency key applies to every payment method. The backend atomically claims the key before branching. Repeating the same normalized request returns its existing result or processing status. Reusing the key with a different normalized request, including a different payment method or a different `pointsToUse`, returns `409 Conflict`. An omitted `pointsToUse` normalizes to 0, so existing COD receipts retain their original replay behavior.
- The buyer may pay part of an order with points (see [Points wallet](#points-wallet)). The cash payable is the order total after items, shipping and voucher, minus the points used.
- VNPAY checkout validates the cash payable as integer VND against the project limits of 5,000 through 50,000,000 VND, inclusive, and the provider’s wire format. The 5,000 VND floor is VNPAY's published minimum. Verify the merchant’s applicable limits before enablement. An invalid cash payable returns `422 Unprocessable Entity` with `VNPAY_AMOUNT_OUT_OF_RANGE` before the backend creates a payment session or holds stock, voucher capacity, points or cart lines.
- A valid VNPAY checkout holds the purchased cart lines, stock, points and any voucher entitlement and capacity. The buyer sees the frozen VND total, the points used and the cash payable, and follows a locally signed URL to VNPAY’s hosted page. The buyer can reopen the checkout status even if the browser return was missed. The signed URL uses the existing checkout deadline.
- Verified capture strictly before the checkout deadline creates exactly one `CONFIRMED` order while all original holds remain active. Confirmation can arrive after the checkout deadline. Finalization uses the frozen quote, points and held voucher benefit even if pricing, promotions, or voucher eligibility have since changed.
- Capture at or after the checkout deadline, or capture first discovered after the holds were released, creates no order. The backend credits the captured cash to the buyer's points in one transaction and returns any held points. Released holds are never reacquired for that payment. Failed or expired checkouts with verified no capture create no order and release all holds, including points.
- At expiry, the hosted payment link is withdrawn and scheduled reconciliation continues. A pending, timed-out, or unknown result retains holds until the backend confirms no funds were captured, finalizes an eligible capture, or reaches the maximum hold duration. The backend reconciles before any release. At the hold limit it releases unresolved holds, opens a manual review, and continues reconciling the original payment. Any capture discovered afterward is credited to the buyer's points in full. A verified capture with an unknown capture time remains under reconciliation while holds are active.
- The buyer can distinguish awaiting payment, reconciliation, manual review after hold release, unpaid failure or expiry, order creation, and points credit for a late capture. Only verified server-to-server IPN or transaction-query evidence can authorize a payment decision. A browser return is read-only, and buyer polling reads persisted status.

## Points wallet

- Each user has an integer points balance. One point is worth one VND. The balance starts at 0 and never goes below 0.
- Every change to the balance is an append-only ledger entry with its type, signed amount, resulting balance, related order or payment session, acting admin when applicable, reason and time. The balance and its ledger change in the same transaction.
- At checkout the buyer may set `pointsToUse`, an integer from 0 up to the lesser of the available balance and the order total. Points are deducted when the order or payment session is accepted. For VNPAY they are held with the other checkout holds and returned in full if the checkout ends without an order.
- The cash payable may be 0 only for COD, which then creates a `PENDING` order with nothing due on delivery. A VNPAY checkout needs a cash payable within the VNPAY range.
- Points are credited when a COD order or VNPAY order is cancelled, and when VNPAY captures cash for a checkout that cannot create an order. Each credit is idempotent per source order or payment.
- An admin can view a user's balance and ledger and record a cash-out with a mandatory note. A cash-out deducts points when the customer collects cash at a store and cannot take the balance below 0. There is no endpoint to add or set points by hand. Points only come from refunds and late-capture credits.
- A buyer can view their own balance and ledger.

## Buyer cancellation and admin review

- The buyer may cancel only their own `PENDING` or `CONFIRMED` orders and must provide a nonblank reason. `SHIPPING`, `COMPLETED`, and `FAILED` return a conflict. Replays return the recorded result where applicable.
- COD cancellation completes immediately, releases inventory once and credits any points the buyer used. A paid VNPAY cancellation creates a request for admin review. An open review pauses fulfillment. Rejection leaves the order confirmed and lifts the pause.
- Admin approval, in one transaction, cancels the order, releases its inventory once and credits the buyer's points with the full amount the order was paid: the captured VND plus the points used. No call is made to VNPAY. Buyers can see request and credit progress.

## Business timestamps

Record quote creation (`quotedAt`), the buyer's payment deadline (`expiresAt`), verified provider capture (`paidAt`), local order placement (`placedAt`), local voucher redemption (`redeemedAt`), and the local points credit (`creditedAt`) as separate events. Use the original payment’s verified VNPAY payment time for capture. Keep an unknown provider event time unset while resolving the evidence. Retain the existing voucher redemption policy for placed orders and release only temporary voucher holds for checkouts that end without an order.

See the [data model and reconciliation policy](data-model.md), [HTTP contract](contracts/http-api.md), and [validation cases](quickstart.md).

## Sandbox readiness

Perform the isolated sandbox checks before implementing the application workflow. Demonstrate that the merchant can complete a browser-based payment, deliver a verifiable IPN, and query the authoritative payment time. Use only an official VNPAY API. Keep the affected workflow blocked if the API or verified payment time is unavailable. A fallback, including Merchant Portal evidence, requires separate approval. Application implementation requires completed feasibility and explicit owner approval. Future production enablement is outside this local project scope.

## Out of scope

- VNPAY refund and refund-query APIs. The sandbox terminal does not support them, and points make them unnecessary. A refund-to-card option could later be added behind a payment gateway interface under a separate spec.
- Partial refunds. A cancellation credits the full amount paid.
- Paying out cash in the application. Cash is handed over at a store and recorded as an admin cash-out.
