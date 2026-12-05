# Product Sharing verification report

## 1. Executive summary

**VERIFIED DEVELOPMENT COMPLETE**

| Item | Value |
| --- | --- |
| Local feature branch | `features/ProductSharing` |
| Base branch | `origin/draft/version-1` |
| Fetched baseline | `e765d823c7915670088a6fde0f7945a89e40f582` |
| Implementation and test revision | `90c5c0532c57a33fdf2167ddfd3cc605ed490195` |
| Final branch tip | Recorded in the delivery response after the evidence commit |
| Worktree | Clean local isolated worktree at `Backend-Product-Sharing` |

The Backend feature is available through the normal public API and Spring MVC routes. The guarded private demo workflow requires a newly approved artifact compatible with V37. Public crawler verification requires a reachable HTTPS deployment.

## 2. Implementation summary

V37 creates `product_share_links`. The eight-character case-sensitive Base62 code is the primary key. The table uses a unique nullable Product UUID, a time zone-aware creation timestamp, and nonnegative bigint counters. POST is lazy and returns a stable link. Resolution rechecks the same published Product projection used by Product Detail. Published out-of-stock products retain their links. Unpublished, archived, missing and deleted products produce generic unavailable pages. Physical deletion leaves a code reservation.

The Backend renders escaped UTF-8 Open Graph HTML with a Product Detail anchor. The page includes current title, description and the catalog's active primary image when the signer can provide a usable URL. Guest and Customer requests share the same identity-free analytics. The API counts accepted share requests, and GET counts successful resolutions. HEAD performs the availability check without counting a visit. Current-state Bearer validation applies when credentials are supplied. Trusted URL settings, no-store HTML, CSP and bounded peer rate limits apply to the new routes.

## 3. Final API contract

| Operation | Input and authorization | Success | Error statuses |
| --- | --- | --- | --- |
| `POST /api/products/{productId}/share-link` | Canonical lowercase UUID, empty body and no query, optional Bearer | 200 JSON object with `productId`, `shortUrl`, `originalUrl` | 400 malformed or unexpected input, 401 invalid Bearer, 404 Product unavailable, 429 with Retry-After, 503 sharing unavailable |
| `GET /s/{shortCode}` | Eight case-sensitive Base62 characters, optional Bearer | 200 UTF-8 HTML, no-store, Open Graph and Product Detail anchor | 401 invalid Bearer, 404 generic unavailable, 429 with Retry-After, 503 temporary failure |
| `HEAD /s/{shortCode}` | Same path and authorization | 200 headers without a body | Same error status and header semantics as GET |

The Product model has no slug or separate enabled flag. Unpublish and archive are the relevant public visibility transitions. API application errors use RFC 9457 Problem Details. Framework-level request rejection and content negotiation continue to follow Spring and the existing security setup. See the [OpenAPI contract](openapi.yaml).

## 4. Architectural decisions and review

- The audited Frontend mounts Vite/React via `createRoot` with `/products/:id`. A direct redirect would depend on crawler-visible Frontend metadata, and no SSR or prerender support was found. A single Backend landing page covers both browsers and crawlers.
- Existing published Product row locks put Product state before link updates. PostgreSQL conflict handling avoids a failed transaction on uniqueness conflicts. Each call tries at most eight random codes. After acquiring the Product lock again during resolution, the service confirms the association still matches, covering deletion and UUID reuse across statements.
- Counters are atomic SQL writes. They are committed with the operation. The live code association is cleared by the foreign key on deletion, retaining the code and its counters.
- V20 and the pinned AI contract accept five enumerated Behavior events. The latter consumes unfiltered bounded history from the Backend, so adding an unknown event would violate its contract or displace existing recommendation inputs. The feature records aggregate intents without emitting a `PRODUCT_SHARE` event, and leaves Guest and Customer Behavior Tracking compatible.
- Rate limits use a bounded per-process, per-peer fixed window with separate API and resolution thresholds. A shared overflow bucket caps allocation. The application does not use incoming Host or forwarded values to construct URLs. A proxy can apply trusted per-client limits at the edge.
- The independent review covered row locks, collision retry, deletion and UUID reuse, counter updates, scoped authorization and HTML rendering. It found no blocking defects and identified two deployment details. Compose now derives the local share origin from its published Backend port. The existing image signer remains subject to capability expiry and external caching. A separate review of the bootstrap preparer confirmed that advancing its exact migration set preserves artifact, schema and startup integrity checks.

## 5. Requirement traceability

Source paths below are relative to the worktree. Sharing Java sources are in `demo/src/main/java/com/example/demo/sharing/` and sharing tests are in `demo/src/test/java/com/example/demo/sharing/`.

| Requirement | Implementation | Verification evidence | Status |
| --- | --- | --- | --- |
| FR-01 self-hosted | `ProductShareController.java`, `ProductSharingProperties.java` | `ProductSharingHttpIT.realHttpPostAndHeadUseTheDocumentedContract` | VERIFIED |
| FR-02 Guest and Customer access | `common/security/CatalogSecurityConfiguration.java` | `guestAndCustomerReuseLazyLinkForOutOfStockProductWithoutBehaviorEvents`, protected API checks | VERIFIED |
| FR-03 Product-level destination | `ProductShareService.java`, `V37__product_share_links.sql` | Product UUID path and destination, no body/query accepted | VERIFIED |
| FR-04 stable identity | `ProductShareStore.java`, V37 | `concurrentFirstShareAndVisitsCommitEveryAcceptedIncrement` | VERIFIED |
| FR-05 lazy creation | `ProductShareService.getOrCreate` | Guest/Customer test checks no row after Product Detail, upgrade test checks no backfill | VERIFIED |
| FR-06 no expiry | V37, `ProductShareService.java` | Schema and service review | VERIFIED |
| FR-07 current Product information | `ProductShareService.resolve`, `ProductSharePage.java` | `lifecycleAndMetadataStayCurrentAndUnavailableResponsesAreGeneric` | VERIFIED |
| FR-08 out-of-stock eligibility | Existing `ProductRepository.findPublishedForShare` | Guest/Customer test uses zero inventory | VERIFIED |
| FR-09 unavailable and removed | V37 nullable FK, Product read lock and generic HTML | Lifecycle test, `deletionAndUuidReuseWhileResolutionIsInFlightCannotReviveOldLink`, `shareWaitsForInFlightVisibilityChangeOrDeletion` | VERIFIED |
| Short-code rules and concurrency | `ShortCodeGenerator.java`, `ProductShareStore.java` and V37 | `ProductSharingTest`, `twoConcurrentProductsRetryARealUniqueCodeCollisionAndKeepCaseSensitiveCodes`, exhaustion and rollback | VERIFIED |
| Schema and migration | `demo/src/main/resources/db/migration/V37__product_share_links.sql` | Fresh app Testcontainer startup and `ProductShareMigrationIT.upgradeFrom36PreservesProductsAndEnforcesLinkConstraints` | VERIFIED |
| API-01 and API-02 | `ProductShareController.java`, `docs/product-sharing/openapi.yaml` | `ProductSharingHttpIT` exercises both routes and JSON, HTML and HEAD contracts | VERIFIED |
| Social Preview | `ProductSharePage.java`, existing catalog signer | Unicode, escaping, fallback and cache checks in the unit and HTTP suites | VERIFIED LOCALLY |
| Share request and visit analytics | `ProductShareStore.java`, `ProductShareService.java` | Concurrent updates, rejected requests, HEAD, rollback and failed resolution | VERIFIED |
| Behavior compatibility | Unchanged V20, `BehaviorService`, `RecommendationStore` and AI event contract | Contract inspection, no-event assertion and real `RecommendationHttpIT` | EXTENSION DEFERRED |
| Security | `CatalogSecurityConfiguration.java`, URL validation, escaping and limiter | Invalid inputs, Host and Forwarded manipulation, auth regression, 429 and HTML safety | VERIFIED |
| Configuration and deployment | `application.properties`, `.env.example`, `compose.dev.yaml` | Configuration unit tests and rendered Compose default, custom and override cases | VERIFIED LOCALLY |
| Frontend and external integration | `docs/product-sharing/frontend-integration.md` | Official docs reviewed. Zalo generator embed and both public crawler previews require live validation. | GUIDE COMPLETE |
| Backward compatibility and acceptance | Existing Maven lifecycle, independent review and Git diff | Full suite report below. Bootstrap preparer V37 compatibility checked offline. | VERIFIED |

## 6. Test results

The full run on `90c5c0532c57a33fdf2167ddfd3cc605ed490195` ran `bash mvnw -B -ntp clean verify` from the detached verification worktree's `demo` directory. Maven reported **BUILD SUCCESS** after 21 minutes and 6 seconds. Counts were reconciled against distinct JUnit XML test cases.

| Test category | Executed | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: |
| Surefire | 1,082 | 0 | 0 | 0 |
| Failsafe | 985 | 0 | 0 | 0 |
| Focused rerun, also covered by full Maven total | 59 | 0 | 0 | 0 |
| Compose, OpenAPI and bootstrap checks | 6 | 0 | 0 | 0 |

The full run includes the real Backend-to-uvicorn `RecommendationHttpIT`, all 42 focused sharing cases, and the two existing migration test classes with their V37 expectations. The 2,067 Maven tests include the focused tests once.

- Full Maven log: `/tmp/cham-product-sharing-verify.RVRumA/backend-final-verify.log`
- Surefire and Failsafe reports: `/tmp/cham-product-sharing-verify.RVRumA/Backend-Final/demo/target/surefire-reports` and `/tmp/cham-product-sharing-verify.RVRumA/Backend-Final/demo/target/failsafe-reports`
- Focused log: `/tmp/product-sharing-migration-regression.log`

The first full run at `cc521fd8fb9d3139182c315e928d917b1364ae7b` passed 1,075 Surefire tests and reported 8 assertion failures among 984 Failsafe tests. Two existing test classes migrated to the newest schema while asserting V36. The inventory and voucher upgrade tests now assert V37 and retain their business and database checks.

The post-fix focused run used `mvn -B -ntp -f demo/pom.xml -Dtest=ProductSharingTest,ProductShareServiceTest -Dit.test=ProductSharingHttpIT,ProductShareMigrationIT,InventoryMigrationIT,VoucherMigrationIT verify`. It passed 29 Surefire and 30 Failsafe cases with no failures, errors or skips. PostgreSQL 17.11 enforced uniqueness, case sensitivity, referential integrity and nonnegative counters. The suite forced database conflicts, counted simultaneous successful requests and coordinated Product visibility and deletion races.

The verification workspace used Java 25, Docker and the real CI-pinned AI source `ee49f95e29511debb8dc8c302cb6f6d808bc7175` with Python 3.12.3 and `uv sync --locked`. Local uv was 0.13.10, and the workflow pins 0.12.21. Its Backend checkout is detached and used for test evidence only. The feature branch is in the separate development worktree.

Additional checks rendered three Compose settings, parsed the OpenAPI YAML and verified that the private bootstrap preparer accepts exactly V1–V37 while rejecting the V36-only fixture. All seven scenarios in the source workload performance regression met their configured p95 budgets. The full private artifact was unavailable.

## 7. Documentation

- [Technical design and audit](design.md)
- [Development checklist](checklist.md)
- [OpenAPI](openapi.yaml)
- [Frontend Integration Guide](frontend-integration.md)
- [Verification report](verification.md)

## 8. Deployment readiness

For the local JVM, the public share URL defaults to port 8080 and the Frontend to port 5173. Docker Compose uses the published Backend host port unless the share base is set explicitly. Configure `APP_FRONTEND_BASE_URL`, `APP_PUBLIC_SHARE_BASE_URL`, the public image-signing endpoint and an appropriate fallback image. Keep `/s/*` routed to Backend before SPA fallback and forward GET and HEAD without edge HTML caching. For an origin or path change, preserve routing for already-issued share URLs.

Public HTTPS and image access are prerequisites for Meta Sharing Debugger and Zalo test-device validation. The Frontend guide provides the testing procedure. The private demo artifact requires approval and revalidation under its existing bootstrap safeguards. A standalone Flyway upgrade from V36 was verified against a seeded PostgreSQL database.

## 9. Known limitations

- The test environment verified HTML and signed URL generation locally. Facebook and Zalo remote crawler checks and the interactive Zalo embed remain pending.
- External caches may retain metadata. A signed image can expire before a delayed crawler fetch, or remain independently accessible until its existing signature expires after a Product is hidden.
- Counters include automated qualifying GETs and repeated requests. They measure requests and visits, with no external delivery confirmation or unique-reader identity.
- Limits are isolated by process. Behind shared NAT or proxy peers, multiple recipients share a bucket. Configure edge controls for per-client or distributed limits.
- Behavior intent stays aggregated in Product Sharing. V20 and the AI consumer still constrain user-level Behavior events.
- The branch requires an approved V37 artifact for guarded demo initialization and reset. Earlier approved artifacts target V30, and the fetched baseline already required a compatible V36 artifact.

## 10. Git status

The implementation is committed locally on `features/ProductSharing` in an isolated worktree based on the originally fetched target. During verification, `origin/draft/version-1` advanced to `6e7863d7cd4da05052a9c753acc51d0039647755`, which changes only a presigned-image assertion in the Recommendation integration test. The feature stays on the recorded baseline and has no overlapping edits with that commit. No push, Pull Request, merge into the target branch or deployment was performed.
