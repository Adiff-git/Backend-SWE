# Product Sharing development checklist

The technical [design](design.md) records the baseline, implementation choices and relevant source locations. The [verification report](verification.md) records the full build and remaining deployment checks.

| Requirement | Implementation | Required test and actual evidence | Status |
| --- | --- | --- | --- |
| FR-01 Self-hosted product shortener | `ProductShareController`, `ProductSharingProperties` | HTTP tests create and resolve Backend-owned 8-character URLs | VERIFIED |
| FR-02 Public access | `CatalogSecurityConfiguration`, `ProductShareController` | Guest and logged-in Customer get the same link. Invalid Bearer is rejected. | VERIFIED |
| FR-03 Product-level association | V37 Product FK, UUID config route | API returns a Product UUID and a Product Detail URL. Inputs with a body/query are rejected. | VERIFIED |
| FR-04 One stable link | V37 unique association, `ProductShareStore` | Twelve simultaneous first requests create one association and return one code | VERIFIED |
| FR-05 Lazy creation | `ProductShareService.getOrCreate` | Ordinary Product Detail leaves sharing storage empty. First POST creates the row. V36 upgrade performs no backfill. | VERIFIED |
| FR-06 No expiration | V37 has creation time and counters, and the service has no time-based lifecycle | Schema and service review | VERIFIED |
| FR-07 Updates | `ProductShareService.resolve` reuses the public catalog read and current gallery | Updated name, description and image appear under the original link | VERIFIED |
| FR-08 Out of stock | Reuse `findPublishedForShare` independently of inventory | Product Detail shows zero available quantity and its share API succeeds | VERIFIED |
| FR-09 Product unavailable and deleted | Product read lock, generic page, V37 deletion tombstone | Hidden, Draft, Archived and deleted Products are unavailable. Restore reuses the code. UUID reuse cannot resurrect the old link. | VERIFIED |
| Short code and database | `ShortCodeGenerator`, V37, PostgreSQL conflict handling | Format and case, V1–V37 fresh start, V36 upgrade, constraints, rollback, forced collision and exhaustion | VERIFIED |
| API-01 POST | `ProductShareController.share`, `openapi.yaml` | JSON fields, 200/400/401/404/429/503 paths and real HTTP POST | VERIFIED |
| API-02 GET/HEAD | `ProductShareController.resolve`, `openapi.yaml` | HTML, headers, malformed/unknown codes and socket HEAD without a body or increment | VERIFIED |
| Social preview | `ProductSharePage`, current gallery signing and optional fallback | Open Graph fields, canonical URL, no script, safe HTML, Vietnamese, unavailable image fallback | VERIFIED LOCALLY |
| Share-request analytics | `ProductShareStore.countExistingRequest`, insert count | Concurrent accepted requests, transaction rollback and rejection paths | VERIFIED |
| Visit analytics | `ProductShareStore.countVisit` inside resolution transaction | Concurrent visit counts, error/HEAD exclusions, overflow rollback | VERIFIED |
| Behavior Tracking | Aggregate intent only, strict V20 and AI enum remain unchanged | HTTP test verifies that a Customer or Guest share creates no Behavior event. See compatibility evidence in the design. | COMPATIBILITY VERIFIED, EXTENSION DEFERRED |
| Configuration and security | Trusted URL validation, scoped security, bounded limiter, Compose published port | Unsafe config, untrusted headers, XSS payloads, 429 and protected API regression. Compose default/custom/override configuration rendered. | VERIFIED |
| Frontend integration | `frontend-integration.md` and `openapi.yaml` | API contract checked against implementation. Official Meta, Zalo and web API references reviewed. | VERIFIED LOCALLY |
| Full regression and independent review | Maven reports and review against the fetched base | See the [verification report](verification.md). | VERIFIED |
| External Facebook/Zalo preview and private demo bootstrap | Public HTTPS origin/media and approved V37 artifact respectively | Independent verification requires deployment inputs. | PENDING |
