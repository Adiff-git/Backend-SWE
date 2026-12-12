# Quickstart — Store Settings & Homepage Content

## Storefront (public, no token needed)

```http
GET /api/store      → { store: {name, hotline, email}, branches: [{name, address, phone, openingHours}] }
GET /api/homepage   → { banners: [{imageUrl, title, subtitle, linkPath}], featuredProducts: [ProductListingItem] }
```

- Only active branches and currently visible banners are returned, in display order.
- `featuredProducts` uses the same card shape as `/api/recommendations`.
- `imageUrl` is a temporary signed URL: use it right away, do not store it.
- `linkPath` is a storefront path such as `/products?category=laptop`; route it inside the app.
- Render every text field as plain text, never as HTML.

## Admin editor (`ROLE_ADMIN` bearer token)

1. `GET /api/admin/store-settings` and keep `version`.
2. For a new banner image: `POST /api/image-uploads`, upload the file to the returned URL, then
   `POST /api/image-uploads/{imageId}/complete`. Use that `imageId` in the banner.
3. `PUT /api/admin/store-settings` with the whole configuration and `"expectedVersion": <version>`.
   Send every property; use `null` for empty optional values and `[]` for empty lists.

```json
{
  "expectedVersion": 0,
  "store": {"name": "Chạm Tech", "hotline": "1900 1234", "email": "support@chamtech.vn"},
  "branches": [
    {"name": "Quận 1", "address": "12 Lê Lợi, Quận 1, TP.HCM", "phone": "028 1234 5678",
     "openingHours": "08:00-21:00", "active": true}
  ],
  "banners": [
    {"imageId": "8f1c…", "title": "Year-end sale", "subtitle": null, "linkPath": "/products?category=laptop",
     "active": true, "startsAt": "2026-12-20T00:00:00Z", "endsAt": "2027-01-01T00:00:00Z"}
  ],
  "featuredProductIds": ["2b7e…", "91d0…"]
}
```

| Status | `code` | What the UI should do |
|---|---|---|
| 200 | — | Show the saved configuration; it is live immediately |
| 400 | `STORE_SETTINGS_INVALID` | Show `fieldErrors` next to the fields (keys like `branches[0].phone`) |
| 409 | `STORE_SETTINGS_STALE` | Another admin saved first: reload and let the admin review |
| 415 | `STORE_SETTINGS_MEDIA_TYPE` | Send `Content-Type: application/json` |
| 422 | `STORE_SETTINGS_REFERENCE_INVALID` | Remove the unpublished product or re-upload the image (`fieldErrors`) |

`GET /api/admin/store-settings/revisions?page=0&size=20` lists who saved which version and when, with a snapshot of each version.

## Limits

20 branches, 10 banners, 12 featured products. Shipping fee (30,000 VND) and payment methods are not edited here.
