# Product Sharing frontend integration

## API reference

`POST /api/products/{productId}/share-link` takes the canonical lowercase Product UUID. Use the public catalog API base. Send no body or query parameters. Guests send no Authorization header. Customers may use their usual Bearer header. The same link is returned to everyone for a Product. A successful response is a plain JSON object, matching public catalog responses.

```bash
curl -i -X POST http://localhost:18081/api/products/13d282fb-ffcd-40c3-a1bb-764c5f0d167e/share-link
```

```json
{
  "productId": "13d282fb-ffcd-40c3-a1bb-764c5f0d167e",
  "shortUrl": "http://localhost:18081/s/aB3xK9pL",
  "originalUrl": "http://localhost:5173/products/13d282fb-ffcd-40c3-a1bb-764c5f0d167e"
}
```

| HTTP status | Meaning and handling |
| --- | --- |
| 200 | Link created or reused. Share the returned `shortUrl`. |
| 400 | Invalid Product UUID, body or query. Use the Product Detail UUID as a path segment. |
| 401 | Supplied Bearer credentials were rejected. Use the existing session recovery flow. Guest requests omit the header. |
| 404 | Product is absent or currently unavailable. Show a generic Product unavailable message. |
| 429 | Request limit exceeded. Use the `Retry-After` seconds header to enable retry. |
| 503 | Backend could not complete the operation. Show a retry action. |

Application errors use RFC 9457 JSON fields such as `type`, `title`, `status`, `detail` and `instance`. A `200` increments the accepted share-request counter. Link identity is idempotent, while each accepted request counts independently. See [OpenAPI](openapi.yaml) for the wire contract.

## Share modal flow

1. On Product Detail, open the share modal when the user clicks Share. Start a bodyless POST using the current Product UUID and show a loading state while it is pending.
2. Disable sharing actions during loading. Keep one request in flight per open modal and retain the returned short URL until that modal closes or the Product changes.
3. Use the same short URL for every method. Present an accessible error message on failure and offer retry for transient errors. On 404, leave sharing actions disabled.
4. Run clipboard, popup and native sharing directly from the user's action within the modal. The destination and final confirmation are chosen by the user in the relevant platform.

```javascript
async function loadProductShare(apiBase, productId, accessToken) {
  const headers = accessToken ? { Authorization: `Bearer ${accessToken}` } : {};
  const response = await fetch(
    `${apiBase.replace(/\/$/, '')}/api/products/${encodeURIComponent(productId)}/share-link`,
    { method: 'POST', headers },
  );

  if (!response.ok) {
    return { error: response.status, retryAfter: response.headers.get('Retry-After') };
  }
  return { link: await response.json() };
}
```

Expect `apiBase` to be the Backend public base including any proxy mount and excluding `/api`. Use the shared API client if it already sets the `/api` prefix or the Bearer scheme. Handle network rejection separately.

### Copy Link

Call `await navigator.clipboard.writeText(shortUrl)` from the button click in a secure context. Show “Link copied” when the promise resolves. On rejection or missing Clipboard API, present the URL in a focusable, read-only field and select it for manual copy. [Clipboard API documentation](https://developer.mozilla.org/en-US/docs/Web/API/Clipboard/writeText)

### Facebook

Register and configure a Meta app for the public Frontend origin and initialize Meta's JavaScript SDK with that app ID and a supported SDK version. Once initialized, open the Share Dialog with `FB.ui({ method: 'share', href: shortUrl })` on click. Handle unavailable SDK or blocked popup with the copy option. The dialog opens a Facebook flow where the user can confirm or abandon sharing. [Meta Share Dialog documentation](https://developers.facebook.com/documentation/sharing/reference/share-dialog)

### Zalo

Use the official Social Plugin's **Nút Chia sẻ** generator, set its URL to the returned `shortUrl`, and mount the generated button in the modal after loading the SDK specified by the generator. Verify that reopening the modal with another Product binds the new URL. The public documentation confirmed the Share button entry, but the interactive generator's current embed code and initialization API require Frontend verification. If the official widget cannot be loaded, offer Copy Link and allow the user to paste the URL into Zalo. [Zalo Share plugin](https://developers.zalo.me/docs/social/share)

### Native Web Share

When `navigator.share` is available and `navigator.canShare?.({ url: shortUrl })` does not return false, call `await navigator.share({ url: shortUrl })` from the button click. It requires a secure context and user activation. Treat `AbortError` as cancellation. Offer Copy Link for other failures and browsers without support. The available targets depend on the browser and device. [Web Share API documentation](https://developer.mozilla.org/en-US/docs/Web/API/Navigator/share)

## Landing page and preview

`GET /s/{shortCode}` serves a Vietnamese HTML landing page with Open Graph title, description, current primary image when available, short canonical URL, type and Chạm Tech site name. Recipients follow the page's accessible link to Product Detail. The SPA only needs to continue serving `/products/:id`. If the Product is no longer public, the landing page responds with a generic 404 and no Product metadata. `HEAD` reports status and headers without incrementing visits.

The primary image URL follows existing catalog signing. Its storage origin must be reachable by external crawlers over HTTPS. Signature expiry and social platform caches can affect delayed image fetches. During its remaining lifetime, an image URL issued while a Product was public can still be used independently of the share page. Configure a public fallback asset for cases where the Backend cannot produce a usable primary image URL. The Backend does not probe image resources. Product text, HTML escaping and live metadata changes can be checked locally. Social crawlers need a reachable public HTTPS URL and image.

## Environment and routing

| Environment | `APP_FRONTEND_BASE_URL` | `APP_PUBLIC_SHARE_BASE_URL` | API and routing |
| --- | --- | --- | --- |
| Local JVM | `http://localhost:5173` | `http://localhost:8080` | Backend at 8080 |
| Local Docker Compose | `http://localhost:5173` | `http://localhost:18081` | Compose derives the share URL from the host port unless explicitly overridden |
| Separate public origins | `https://shop.example.com` | `https://api.example.com` | API and `/s/*` on Backend origin |
| One public origin | `https://shop.example.com` | `https://shop.example.com` | Send `/api/*` and `/s/*` to Backend before SPA fallback |

Replace illustrative origins with the actual deployment values. `APP_PRODUCT_DETAIL_PATH` defaults to `/products`. Base URLs accept a mount prefix such as `https://shop.example.com/store`. Use a proxy that strips the external mount before forwarding or match the mount to the Backend servlet context path. Keep `/s/*` free from authentication, bot challenges and CDN response caching. Preserve `GET` and `HEAD` and UTF-8 responses. Use trusted proxy configuration for rate limiting and keep Backend URLs independent of client-supplied headers.

| Optional setting | Default | Purpose |
| --- | --- | --- |
| `APP_PRODUCT_DETAIL_PATH` | `/products` | Path preceding the Product UUID on the Frontend |
| `APP_SHARE_DEFAULT_IMAGE_URL` | Empty | Absolute public fallback asset, preferably HTTPS |
| `APP_SHARE_REQUESTS_PER_MINUTE` | 60 | Share API attempts per transport peer in a one-minute window |
| `APP_SHARE_RESOLUTIONS_PER_MINUTE` | 600 | GET and HEAD resolution attempts per transport peer in a separate window |
| `APP_SHARE_ADDRESS_CAPACITY` | 4096 | Tracked transport peers per window and scope. Additional peers share one overflow bucket. |

The limiter runs independently on each Backend instance. A reverse proxy or corporate NAT can put multiple visitors in one peer bucket. Apply trusted per-client or global rate limits at the edge as needed. Use a stable public origin for issued URLs and preserve routing for existing links if the public origin or mount changes.

After public deployment, create a link for a test Product, fetch the landing and image from outside the server network, and verify 200 HTML, Open Graph values, image MIME type and navigation without JavaScript. Submit the short URL to Meta's Sharing Debugger and use Zalo's configured Share plugin on a test device to confirm the preview. Recheck after updating the Product and after making it unavailable. Previously cached external previews may survive the change. [Meta webmaster guide](https://developers.facebook.com/documentation/sharing/webmasters)

The guarded private demo bootstrap requires an artifact approved for the V1–V37 migration and current helper fingerprints. Earlier demo releases cannot initialize this branch. A standalone Backend with Flyway and a compatible PostgreSQL database can use the feature without the private artifact.
