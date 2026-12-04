# API

Admin Bearer JWT required. POST and GET /api/admin/vouchers, GET and PATCH /api/admin/vouchers/{id}, PATCH /api/admin/vouchers/{id}/status and POST /api/admin/vouchers/{id}/grants. Create and grant return 201. Validation errors return 400, absent resources 404, duplicate codes/grants or conflicting lifecycle changes 409. Definition PATCH preserves omitted fields and allows null for nullable fields.

## Lifecycle

| Field | Before any issuance or redemption | After issuance or redemption |
|---|---|---|
| Code, type, value, subtotal, cap, dates and limits | Editable | Frozen |
| Title and description | Editable | Editable |
| Enabled | Status route | Status route |

The status route uses `{"enabled":false}`. The grants route uses `{"customerId":42}` and returns `voucherId,walletEntitlementId`. Definition and usage responses contain `id,definition,status,redeemedCount,remainingGlobalUsage,grantCount`. Unlimited global capacity is null. Time bounds are inclusive start and exclusive expiration. Scheduled enabled vouchers can become active at their start. Issuance requires current ACTIVE status and an eligible, active customer. Direct issuance rejects an existing historical entitlement regardless of its state.

List accepts `q,type,status,sort,page,size`. Query matches code/title substrings case-insensitively. Enum values for status are DISABLED, SCHEDULED, EXPIRED, EXHAUSTED and ACTIVE. Sort values are NEWEST (default), OLDEST, CODE_ASC and CODE_DESC. Page defaults to 0 and size to 20, bounded 1–100. Response includes `items,page,size,totalElements,totalPages`. Authorization errors are 401 or 403. Domain and validation errors use `application/problem+json`.
