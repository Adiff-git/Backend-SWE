# HTTP Contract: Customer Order Management

**Inventory follow-up (2026-11-20):** [Inventory Management](../../010-inventory-management/spec.md) supersedes the earlier Inventory exclusions only for the implemented deltas below. See its [validation record](../../010-inventory-management/implementation-validation.md). Existing routes, strict inputs, authorization, money and immutable historical receipts remain unchanged. Admin supply, public receipt confirmation, FAILED processing, payment and expiry producers remain deferred.

The customer routes below require current-state bearer authentication and MANAGE_ORDER. Ownership comes from the authenticated identity. Responses use `Cache-Control: private, no-store`. See [the complete OpenAPI contract](../../../docs/openapi.json) for checkout and administrator operations.

## GET /api/me/orders

No body. Only the following query parameters, each at most once:

| Parameter | Omitted | Accepted explicit value |
| --- | --- | --- |
| page | 0 | Canonical nonnegative decimal int, <=2147483647 |
| size | 20 | Canonical decimal int, 1..100 |
| status | All statuses | PENDING, CONFIRMED, SHIPPING, COMPLETED, CANCELLED, FAILED, exact case |
| from | No lower bound | Inclusive ISO-8601 date-time on `placedAt`, with an explicit UTC offset |
| to | No upper bound | Exclusive ISO-8601 date-time on `placedAt`, with an explicit UTC offset |
| sort | placedAt,desc | placedAt,asc / placedAt,desc / payableTotal,asc / payableTotal,desc |

Each time bound is optional. When both are supplied, `from` must be earlier than `to`. Bounds must fall within UTC years 0001–9999 and be representable at microsecond precision. To include an entire calendar day, send its local midnight as `from` and the next day's local midnight as `to`, with their UTC offsets. For example, `?from=2026-12-13T00:00:00%2B07:00&to=2026-12-14T00:00:00%2B07:00` selects December 13 in Vietnam time.

Append id ascending as unique tie-breaker. Apply ownership, status and placement bounds before sorting, counting and paging. Reject blanks, duplicate parameters even with equal values, null-like text, unknown parameters, malformed values, parameter range overflow and unsupported sorting with 400. Page/size grammar is 0 or a nonzero digit followed by digits, subject to range; no signs/whitespace/leading zeroes. Count matching owned orders first as totalElements (public totalItems), then compute offset=(long)page*size, widening before multiplication. If offset >= totalElements, return 200 with items=[] and accurate requested page/size, totalItems and totalPages without executing paginated content or preview queries. A large accepted page value is not invalid merely because its offset exceeds Integer.MAX_VALUE.

For offset < totalElements, fetch the requested content. At offset <= Integer.MAX_VALUE use the normal bounded JPA pagination path; at offset > Integer.MAX_VALUE use the explicit bound long SQL OFFSET repository path, never JPA setFirstResult or an int narrowing/wrap/clamp. Preserve identical ownership, status and placement predicates, sort allowlist, ID tie-breaker and metadata on both paths. Example empty shortcut: page=2147483647,size=100,totalElements=125 gives exact offset=214748364700, items=[],totalItems=125,totalPages=2. Synthetic nonempty fallback: page=1073741824,size=2,totalElements=2147483649 gives offset=2147483648 and totalPages=1073741825; return the selected content through the long-offset path. Counts remain a snapshot of the count statement under READ COMMITTED; concurrent changes can shift content, as already documented.

200 response:

```json
{
  "items": [{
    "id": 41,
    "orderNumber": "TEST-ORDER-41",
    "placedAt": "2026-11-01T08:00:00Z",
    "status": "CONFIRMED",
    "paymentStatus": "PAID",
    "payableTotal": {"amount": 350000, "currency": "VND"},
    "itemCount": 4,
    "itemPreview": [{
      "id": 101,
      "productNameSnapshot": "Historical product name",
      "variantSkuSnapshot": "SKU-OLD",
      "variantOptionsSnapshot": {"color": "Blue"},
      "quantity": 2,
      "primaryImageUrl": null
    }, {
      "id": 102,
      "productNameSnapshot": "Historical accessory",
      "variantSkuSnapshot": "ACC-OLD",
      "variantOptionsSnapshot": {},
      "quantity": 1,
      "primaryImageUrl": null
    }, {
      "id": 103,
      "productNameSnapshot": "Historical cable",
      "variantSkuSnapshot": "CABLE-OLD",
      "variantOptionsSnapshot": {},
      "quantity": 1,
      "primaryImageUrl": null
    }],
    "remainingItemCount": 1
  }],
  "page": 0,
  "size": 20,
  "totalItems": 1,
  "totalPages": 1
}
```

Counts are integers: itemCount counts distinct order rows, never purchased quantity; remainingItemCount=max(itemCount-3,0). Preview is exactly min(3,itemCount) rows ordered by item ID ascending and contains only the displayed preview fields. Summary has no recipient/address, unit/line prices, full item data or cancellation metadata. Empty result: items=[], totalItems=0, totalPages=0. Beyond-last: items=[] with matching totals preserved. totalPages=ceil(totalItems/size), computed without overflow; page metadata uses int and totalItems uses long consistent with existing page DTOs. If totalPages cannot be represented, fail safely rather than wrap; no practical capacity promise beyond the accepted fixture corpus.

`paymentStatus` can be `UNPAID`, `PAID`, `VOID`, `REFUNDED`, or null for an order without a payment record.

## GET /api/me/orders/{orderId}

Canonical positive base-10 Long ID (1..9223372036854775807), no signs/leading zeroes. No body/query parameters. Invalid syntax/range is 400; valid but unknown/unowned is the same 404.

200 response fields:

| Field | Type / rule |
| --- | --- |
| id | Positive integer order ID |
| orderNumber | Immutable unique string |
| placedAt | UTC absolute timestamp |
| status | One of the six statuses |
| recipientNameSnapshot, recipientPhoneSnapshot, deliveryAddressSnapshot | Required historical strings |
| merchandiseTotal, payableTotal | Stored money objects, amount exact whole VND integer, currency VND |
| cancelledAt, completedAt | Timestamp or explicit null according to lifecycle |
| cancellationReason | Stored string or explicit null |
| items | All complete historical rows, ID ascending |
| voucherDiscount, voucher | Stored discount and voucher snapshot |
| shippingFee, paymentMethodId, note | Stored shipping fee, payment method and customer note |
| pointsUsedVnd, cashPayableVnd | Whole VND paid with points and owed in cash |
| payment | Optional payment record with method, status, amounts and available payment timestamps |
| cancellationRequest, creditedVnd | Latest VNPAY cancellation request and any amount credited to points |

Complete item fields: id; productId/productVariantId (UUID strings or null); productNameSnapshot; variantSkuSnapshot; variantOptionsSnapshot (string map); quantity (positive integer); unitPriceSnapshot/lineTotal (money objects); primaryImageUrl (string or null). The buyer view omits the administrators who collected cash or decided a cancellation request. productId and productVariantId can independently be null. No current price/name/address value replaces a snapshot. Image absence does not omit a row.

## POST /api/me/orders/{orderId}/cancel

Same identifier grammar and no query. COD or legacy orders can cancel immediately from PENDING or CONFIRMED with a bodyless 204. Cancellation releases managed stock and credits back any spent points. An eligible repeat returns 204. A first cancellation sampled before placement returns 409.

A CONFIRMED VNPAY order requires a nonblank reason. An open request returns 202. A repeated cancellation after approval returns 200 with the refunded request. A rejection allows a new eligible request. Approval cancels the order and credits the paid amount to points.

| Body/field | Meaning/result |
| --- | --- |
| Absent or zero-byte body | No reason |
| {} or omitted reason | No reason |
| {"reason":null} | No reason |
| String reason | Trim with Java String.strip semantics; whitespace-only becomes no reason; count Unicode code points after stripping; maximum 500 |
| Nonblank normalized reason within 500 code points | Store once on the successful first cancellation |
| Overlong reason | 400 |
| Non-string reason except null | 400 |
| Duplicate/unknown fields, owner/status overrides | 400 |
| Top-level null/array/scalar, whitespace-only bytes, malformed/trailing JSON | 400 |
| Nonempty body with incompatible/missing JSON Content-Type | 415 |

Accept application/json and compatible application/*+json for nonempty bodies; empty body needs no Content-Type. Reject unsupported content types through the existing MVC/media-type error pipeline with safe ProblemDetail; do not silently parse arbitrary payloads.

## Errors, precedence and privacy

| Condition | Status / safe code |
| --- | --- |
| Missing/invalid token; unavailable/inactive customer/session | 401; existing authentication ProblemDetail and WWW-Authenticate: Bearer |
| Valid identity without MANAGE_ORDER | 403; existing access-denied contract |
| Invalid route input/query/body | 400 INVALID_ORDER_REQUEST |
| Unknown or foreign order after valid input | 404 ORDER_NOT_FOUND, identical message/shape |
| Owned SHIPPING/COMPLETED cancellation | 409 ORDER_CONFLICT |
| Current clock precedes placedAt on an eligible first cancellation | 409 ORDER_CONFLICT; no changes; valid CANCELLED repeats bypass this clock check |
| Lock timeout/deadlock recognized by existing infrastructure mapping | 409 safe concurrent-update outcome |
| Nonempty cancellation body with unsupported/missing JSON media type | 415 safe ProblemDetail; empty body needs no Content-Type |
| Unexpected database/infrastructure failure | 500 safe established message |

Authentication/permission checks precede controller/business access. After access checks, validate shape/identifier before owned lookup; unknown/foreign requests with valid shape always match. A malformed repeat is 400/415, not unconditional success. Errors follow existing ApiError ProblemDetail fields type/title/status/detail/instance and timestamp/message/path/fieldErrors extensions; do not introduce a mandatory code on pre-existing security/infrastructure responses. Where current global handling would incorrectly turn 415 into 500, add only the applicable safe MVC exception mapping rather than replacing the error contract. No error returns another owner's fields, SQL details or tokens.

Receipt-confirmation URLs remain unsupported by route/security configuration; do not add a special placeholder endpoint or promise a new status for unsupported URLs. Regression tests verify no transition/data changes occur. Normal offset pages may shift under concurrent changes; unchanged-data stability is the guarantee. Signed image access remains subject to existing expiry, with no immediate revocation promise.

Inventory-managed first cancellation releases its exact ACTIVE allocations atomically with CANCELLED/cancelledAt, decreasing reserved only. Explicit legacy and valid repeated CANCELLED204 skip Inventory; repeats preserve the first timestamp/reason before Clock sampling. SHIPPING, COMPLETED and FAILED reject cancellation409. Recognized Inventory integrity conflicts return safe409 INVENTORY_CONFLICT; current ownership/security and private,no-store apply to successes and errors. Allocations/counters/managed flags are never public input or Order response fields. No public completion/refusal endpoint is added.


## Voucher integration follow-up — feature011

The earlier Voucher exclusion is superseded by feature011: summary/detail add stored original voucherDiscount and nullable immutable snapshots; payable sorting and historical items remain unchanged. Legacy zero/null history retains original payable amounts. Cancellation/completion contain no Voucher policy calls or status-driven quota reconciliation. Verified targeted deltas and the separately tracked unrestricted completion gate are recorded in [Voucher execution evidence](../../011-voucher-support/implementation-validation.md). Earlier completed tasks and their historical execution records are preserved; this follow-up adds no admin/code/public-discovery/cancellation-quota contract.
