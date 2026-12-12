# Store Settings & Homepage Content (UC-047)

Admins edit the store profile, branch list, homepage banners and featured products as one versioned configuration. The storefront reads the saved configuration through two public endpoints. Saving applies immediately; there is no draft or preview.

## Scope

In scope: store profile (name, hotline, support email), branches, banners, featured products, revision history.

Out of scope for this feature (decided 2026-12-10):
- Shipping fee stays fixed at 30,000 VND. It is enforced by checkout code and the V39 database constraints, and is not editable here.
- Payment method toggles. Only COD exists; no external gateway is implied.
- Draft/preview/publish workflow.

## Behaviour

- **S1** One configuration exists. It starts at version 0 with store name "Chạm Tech" and empty lists.
- **S2** `PUT /api/admin/store-settings` replaces the whole configuration. Every property is required; optional values are sent as explicit `null`, lists as `[]`. Omitted or unknown properties are rejected with 400.
- **S3** `expectedVersion` must equal the current version, otherwise 409 and nothing changes (UC-047 A5). A successful save increments the version by one.
- **S4** Each save records a revision: version, acting admin ID, time and a JSON snapshot of the saved configuration. Revisions are never edited.
- **S5** Order snapshots, prices and shipping fees of existing orders are never touched.
- **S6** Text is plain text. Values are trimmed; blank required values, control characters, `<` and `>` are rejected.

## Validation (400 with `fieldErrors`)

| Field | Rule |
|---|---|
| `store.name` | Required, 1–120 characters |
| `store.hotline` | Optional, 6–20 characters of digits, spaces and `+ ( ) . -`, at least 6 digits |
| `store.email` | Optional, valid email, at most 254 characters |
| `branches` | At most 20 |
| `branches[i].name` | Required, 1–120 |
| `branches[i].address` | Required, 1–300 |
| `branches[i].phone` | Optional, same rule as hotline |
| `branches[i].openingHours` | Optional, at most 120 |
| `branches[i].active` | Required boolean |
| `banners` | At most 10 |
| `banners[i].imageId` | Required UUID |
| `banners[i].title` | Required, 1–120 |
| `banners[i].subtitle` | Optional, at most 300 |
| `banners[i].linkPath` | Optional storefront path: starts with one `/`, at most 300, no scheme, no whitespace or backslash |
| `banners[i].active` | Required boolean |
| `banners[i].startsAt`, `endsAt` | Optional instants; when both are set, `endsAt` is after `startsAt` |
| `featuredProductIds` | At most 12 unique UUIDs |

## Reference checks (422 with `fieldErrors`)

- **R1** Each featured product must exist and be PUBLISHED at save time (UC-047 A2).
- **R2** A banner image that is not already used by the saved configuration must be a COMPLETED upload owned by the acting admin, and its object must exist (UC-047 A3). Images kept from the previous version are not re-checked, so another admin can save without owning them.

## Endpoints

| Method | Path | Access | Result |
|---|---|---|---|
| GET | `/api/admin/store-settings` | ROLE_ADMIN | Current configuration with version, last editor and signed banner image URLs |
| PUT | `/api/admin/store-settings` | ROLE_ADMIN | 200 with the saved configuration; 400, 409, 422 as above |
| GET | `/api/admin/store-settings/revisions?page&size` | ROLE_ADMIN | Revisions newest first; `size` 1–100, default 20 |
| GET | `/api/store` | Public | Store profile and active branches |
| GET | `/api/homepage` | Public | Visible banners and featured products |

Public reads:
- **P1** A banner is visible when `active` is true and the current time is within `[startsAt, endsAt)`, open ends allowed. Banners whose image URL cannot be signed are left out.
- **P2** Featured products are returned as `ProductListingItem` in saved order, skipping products that are no longer published.
- **P3** Responses carry `Cache-Control: no-store`, so a save is visible on the next request.

Errors use the existing `ApiError` ProblemDetail. 401 for a missing or invalid token, 403 for non-admins on admin paths.
