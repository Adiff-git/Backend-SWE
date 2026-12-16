# Plan — Store Settings & Homepage Content

## Domain

New domain package `com.example.demo.store` with the constitution layers: controller, dto/request, dto/response, entity, repository, service (interface + impl), validator, converter, exception.

Cross-domain calls go through the owning domain:
- `ProductCatalogService.getPublishedProductEntity` checks featured products (R1).
- `MediaService.validateImageForAttachment` checks new banner images (R2); `MediaService.getSafeAttachedImages` signs banner URLs.
- `RecommendationHydrator` turns featured IDs into `ProductListingItem`, the same cards as `/api/recommendations` and `/api/chat`.

Dependencies stay acyclic: store → catalog, media, recommendation.

## Data model (V42)

- `store_settings`: single row (`id = 1`), `store_name`, `hotline`, `support_email`, `version`, `updated_by` (FK users), `updated_at`.
- `store_branches`: identity ID, `display_order` (unique), name, address, phone, opening hours, active.
- `homepage_banners`: identity ID, `display_order` (unique), `image_id` (FK image_uploads), title, subtitle, link path, active, `starts_at`, `ends_at`.
- `homepage_featured_products`: `display_order` (PK), `product_id` (FK products, unique).
- `store_settings_revisions`: identity ID, `version` (unique), `actor_user_id` (FK users), `changed_at`, `snapshot` JSONB.

## Write flow

1. Controller reads the JSON body, rejects missing/unknown properties, binds the request DTO.
2. Service runs Bean Validation and the domain validator (400).
3. Outside the transaction: check new banner images through Media (S3 call), check featured products (422).
4. Transaction: lock the settings row `FOR UPDATE`, compare `expectedVersion` (409), replace child rows, bump version, write the revision.

Concurrency: the settings row lock serialises writers; the version check rejects stale edits. No automatic retry.

## Security

Admin paths join the existing catalog/admin filter chain with the `administrator()` rule. Public `GET /api/store` and `GET /api/homepage` join the bearer chain as `permitAll`, like `/api/recommendations`.

## Tests

- Validator and request-reader unit tests (no Spring context).
- HTTP status mapping through MockMvc on the full security chain, in the integration test.
- Integration test (Testcontainers PostgreSQL): admin save/read, stale version, unpublished product, image ownership, public visibility rules, non-admin 403, guest 401 on admin paths, revisions.
