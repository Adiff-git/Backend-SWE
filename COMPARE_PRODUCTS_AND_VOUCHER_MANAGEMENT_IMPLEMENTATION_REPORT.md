# Compare Products and Admin Voucher Management implementation report

## Executive summary

**VERIFIED DEVELOPMENT COMPLETE.** Both backend features were implemented on separate local branches and merged into the local combined branch. Independent verification results and the combined gate appear below. The customer wallet and checkout contracts continue to use entitlements and the existing order snapshot. Frontend runtime compatibility was outside the verification performed.

## Repository baseline

The starting checkout was `feature/compare&manageVoucher` at `c420c4f` with a clean working tree after fetching. It matched `origin/feature/compare&manageVoucher`, `draft/version-1` and `origin/draft/version-1`. The latter is the PR #27 integration tip and includes `89d3a51` (admin catalog, inventory, orders, customers and sales) and the Search and Filter history from `067ba56`. The previous audit's baseline was historical. Its findings were available from prior workspace inspection, but the named untracked report was absent from this checkout at the start of implementation.

After fetch, the selected tip and `origin/main` were 28 and 2 commits ahead respectively. `main...origin/main` was 19 and 5. Remote main's `dfd42c1` adds brand counts, filter options and globally applicable specification filters, with conflicts against draft in search SQL, security, search tests and OpenAPI. Both requested features use the actual tracked target for the user’s feature branch. This delivery covers the existing draft search, filter and sort behavior. Brand counts and filter-options routes are absent from this baseline. Popularity and newest search modes are absent on the inspected integration tips.

The checkout and order paths retain the V26 voucher schema, the prepared pricing instant, an order-wide merchandise subtotal and immutable voucher history. Tests used Java 25, Docker 29.6.0 and isolated PostgreSQL 17 Testcontainers. The checkout's wrapper lacked execute permission in the worktree, so commands invoked it with Bash. The baseline run started before development, and its integration phase ran concurrently in the isolated checkout.

## Compare Products

- The controller accepts two to four canonical product UUIDs with nullable variant UUIDs. Duplicate products and incompatible assigned categories return 400. A missing, unpublished, disabled or mismatched selection returns 404. The request is atomic from the client's perspective.
- The exact assigned category UUID is the canonical comparison subcategory. Products have one assignment. Parent metadata provides context and siblings with different assigned UUIDs remain incompatible.
- Variant selection uses public enabled variants and the listing's default ordering of effective price then variant UUID. The pricing projection evaluates direct sales once per request. A public variant stays eligible when out of stock.
- The response aligns selected variants, original and effective prices, status, review count/average and curated public specification rows. Primary image URLs reuse publication-safe signing and can vary by signature time.
- Normalization uses canonical specification keys and explicitly labelled quantities. Decimal storage units convert with decimal factors, binary units remain raw, and ambiguous values remain raw. An absent fact yields a null cell. Warranty is supplied only for a recognized recorded fact.
- Product summaries, variant pricing, inventory and review counts are fetched in batches. The variant query returns at most one row per requested product. The response exposes stock status and omits inventory counters, storage object keys and internal facts.

## Admin Voucher Management

- Uses the existing Admin JWT and current account/session policy. Issuance obtains a customer lock and uses the same customer qualification as Admin Customer Management before taking the voucher definition lock.
- The create/list/detail/update/status/grants routes operate on the original definition and wallet tables. Code uniqueness is enforced by the existing database constraint. List sorting is deterministic and paginated with a maximum size of 100. Grants, redemptions and remaining capacity are separate fields.
- Fixed discounts use positive whole VND. Percentage values are greater than zero and at most 100 with two decimal places. Caps and minimum subtotals use nonnegative whole VND. Dates have inclusive start and exclusive end boundaries.
- Direct issuance requires an active eligible customer, a currently active definition, quota headroom and absence of any prior entitlement for that customer and definition. One successful request creates the existing usage row when needed and an available entitlement in one transaction. Issue attempts serialize against each other and redemption on the definition lock.
- Activation is separate from definition edits. A scheduled definition can be enabled in advance. Expired or exhausted definitions cannot be newly reactivated. Disabling preserves grants, counters, codes and order history.
- Checkout retains its transaction lock order, event time, usage updates, order-wide arithmetic, single entitlement limit and idempotency receipts. Existing grants can continue to carry the pre-existing multiple-entitlement semantics. Historical order and redemption snapshots remain immutable. Payment and refund are outside the implemented flow.

| Field | Before first grant or redemption | After first grant or redemption |
|---|---|---|
| Code, discount type/value, subtotal, cap, validity and quotas | Editable | Frozen |
| Title and description | Editable | Editable |
| Enabled | Dedicated status route | Dedicated status route |

## Database changes

Neither feature adds or alters a Flyway migration, table, column, index or constraint. The fresh database applies V1–V36. Checkout and Voucher migration tests exercise existing upgrades and historical constraints. No production data was used.

## API inventory

| Method | Endpoint | Authentication | Purpose | Status |
|---|---|---|---|---|
| POST | `/api/products/compare` | Public, optional customer JWT | Compare two to four selected products | New |
| POST | `/api/admin/vouchers` | Admin JWT | Create definition | New |
| GET | `/api/admin/vouchers` | Admin JWT | List definitions with usage | New |
| GET | `/api/admin/vouchers/{id}` | Admin JWT | Read definition and usage | New |
| PATCH | `/api/admin/vouchers/{id}` | Admin JWT | Edit permitted fields | New |
| PATCH | `/api/admin/vouchers/{id}/status` | Admin JWT | Activate or deactivate | New |
| POST | `/api/admin/vouchers/{id}/grants` | Admin JWT | Issue a wallet entitlement | New |

## Approved requirement traceability

| ID | Requirement | Implementation evidence | Test evidence | Status |
|---|---|---|---|---|
| C1 | Two through four products | ProductComparisonRequest | ProductComparisonIT | IMPLEMENTED AND VERIFIED |
| C2 | Same subcategory | ProductComparisonServiceImpl | ProductComparisonIT | IMPLEMENTED AND VERIFIED |
| C3 | Explicit or default variant | CatalogPricingRepositoryImpl | ProductComparisonIT | IMPLEMENTED AND VERIFIED |
| C4 | Guest access | CatalogSecurityConfiguration | ProductComparisonIT | IMPLEMENTED AND VERIFIED |
| C5 | LocalStorage | Frontend guide contract | Frontend-owned, runtime unverified | NOT IMPLEMENTED |
| C6 | Dedicated endpoint | ProductComparisonController | ProductComparisonIT | IMPLEMENTED AND VERIFIED |
| C7 | Missing fact values | ProductComparisonConverter and frontend guide | ProductComparisonIT; N/A rendering frontend-owned | IMPLEMENTED AND VERIFIED |
| C8 | Out-of-stock eligibility | ProductComparisonServiceImpl | ProductComparisonIT | IMPLEMENTED AND VERIFIED |
| C9 | Selective unit normalization | ProductComparisonConverter | ProductComparisonConverterTest and ProductComparisonIT | IMPLEMENTED AND VERIFIED |
| V1 | Admin definition management | AdminVoucherController and AdminVoucherServiceImpl | AdminVoucherIT | IMPLEMENTED AND VERIFIED |
| V2 | Percentage and fixed discounts | AdminVoucherValidator and VoucherCalculator | AdminVoucherIT and AdminVoucherValidatorTest | IMPLEMENTED AND VERIFIED |
| V3 | Order-wide subtotal | CheckoutServiceImpl and VoucherServiceImpl | AdminVoucherIT and VoucherFlowIT | IMPLEMENTED AND VERIFIED |
| V4 | Minimum subtotal | AdminVoucherValidator and VoucherValidator | AdminVoucherIT and existing voucher eligibility tests | IMPLEMENTED AND VERIFIED |
| V5 | Percentage cap | AdminVoucherValidator and VoucherCalculator | AdminVoucherIT | IMPLEMENTED AND VERIFIED |
| V6 | Global and per-customer limits | VoucherServiceImpl and V26 | AdminVoucherIT and VoucherConcurrencyIT | IMPLEMENTED AND VERIFIED |
| V7 | Retained voucher history | Explicit allowed HTTP methods and V26 | AdminVoucherIT and VoucherMigrationIT | IMPLEMENTED AND VERIFIED |
| V8 | Safe fields after issuance/use | AdminVoucherFields and AdminVoucherServiceImpl | AdminVoucherIT | IMPLEMENTED AND VERIFIED |
| V9 | Usage statistics | AdminVoucherRepository | AdminVoucherIT | IMPLEMENTED AND VERIFIED |
| V10 | Direct single-customer issuance | AdminVoucherServiceImpl | AdminVoucherIT concurrent duplicate case | IMPLEMENTED AND VERIFIED |
| V11 | One voucher per order | Existing checkout entitlement and V26 order uniqueness | VoucherConcurrencyIT and AdminVoucherIT | IMPLEMENTED AND VERIFIED |
| V12 | Preserve wallet and checkout | Existing customer routes and history schema | AdminVoucherIT, VoucherFlowIT and checkout regression | IMPLEMENTED AND VERIFIED |

## Testing report

Commands ran from the `demo/` module. Counts are executed tests / failures / errors / skipped.

| Gate | Result | Surefire | Failsafe |
|---|---|---|---|
| Baseline | Failed | 1051 / 0 / 0 / 0 | 964 / 0 / 1 / 0 |
| Baseline recommendation retry | Passed | 1051 / 0 / 0 / 0 | 1 / 0 / 0 / 0 |
| Compare Products | Passed | 1052 / 0 / 0 / 0 | 42 / 0 / 0 / 0 |
| Admin vouchers | Passed | 1052 / 0 / 0 / 0 | 197 / 0 / 0 / 0 |
| Combined | Passed | 1053 / 0 / 0 / 0 | 972 / 0 / 0 / 0 |

- Baseline command: `bash ./mvnw clean verify`.

- Baseline recommendation retry command: `bash ./mvnw -Dit.test=RecommendationHttpIT verify`.

- Compare Products command: `bash ./mvnw -Dit.test=ProductComparisonIT,ProductSearchControllerIT,ProductSearchRepositoryIT,VariantOptionIntegrityIT,CatalogQueryCountIT verify`.

- Admin vouchers command: `bash ./mvnw -Dit.test=AdminVoucherIT,Voucher*IT,CartVoucher*IT,Checkout*IT,AdminOrderApiIT,AdminCustomerApiIT verify`.

- Combined command: `bash ./mvnw clean verify`.

Runtime HTTP smoke. Live OpenAPI routes and authentication metadata verified. Guest comparison validation HTTP 400; unauthenticated voucher list HTTP 401.

Combined tested commit: `2ccbf275c9a7c6e1618125c8a4b3f301efd2c017`. The API flows were exercised through Spring MVC with real PostgreSQL, JWT login and checkout state. The software includes the existing embedded HTTP integration cases. No frontend runtime or CI run was used to qualify this local delivery.

Earlier feature iterations caught two fixture assumptions in comparison, an incorrect assumed cart quantity in the voucher checkout fixture, and an unsupported voucher DELETE returning 500. The latter was corrected by limiting Admin security matchers to the supported method/path combinations. A prior voucher regression invocation overlapped a rebuild of its test classes and hit class loading errors. The definitive runs in the table used sequential builds per worktree. An earlier combined invocation exposed a duplicate Laptop category in a shared test database. The comparison integration class now uses its own disposable PostgreSQL database.

The baseline full run recorded one environmental error. Its isolated path lacked the required sibling `AI-SWE` checkout for `RecommendationHttpIT`. That test passed after linking the existing checkout and rerunning the actual two-service test. The combined worktree is adjacent to the actual `AI-SWE` checkout.

### Existing 1,500-product search workload

| Scenario | Baseline p95 (ms) | Combined p95 (ms) | Test budget (ms) |
|---|---:|---:|---:|
| browse | 64.7 | 112.2 | 500 |
| broad-laptop | 1026.1 | 1371.3 | 1500 |
| fuzzy | 969.9 | 1487.3 | 1500 |
| selective | 533.7 | 821.8 | 1000 |
| brand-category | 14.9 | 31.1 | 500 |
| combined | 274.0 | 303.7 | 500 |
| price-specification | 49.7 | 79.9 | 500 |

## Security and data integrity review

The public endpoint filters published catalog rows and enabled variant ownership after taking the shared product publication locks. Its response shape omits internal fields. Admin mutations share a row lock with redemption, enforce explicit request fields, rely on V26 uniqueness, foreign keys and deferred reconciliation, and use database-backed money and usage data. Duplicate admin grant requests serialize without consuming capacity. The existing checkout event-time and cancellation policies are retained. The tested application issuance route enforces single direct grants, while legacy and externally provisioned data retain their existing schema semantics.

## Git report

| Branch | Local commit |
|---|---|
| Original `feature/compare&manageVoucher` | `c420c4f` |
| Baseline `draft/version-1` | `c420c4f` |
| `features/CompareProducts` | `948e7ee96328a1f2028bd78486b244f9c3652691` |
| `features/AdminVoucherManagement` | `8f0a5e9a1c2ecffddf5fca306c9076d8aa4f8717` |
| `features/CompareProductsAndAdminVouchers` tested tip | `2ccbf275c9a7c6e1618125c8a4b3f301efd2c017` |

The feature branches came from the same baseline. Both were integrated with merge commits. The comparison follow-up moved the orchestration across catalog and review to a comparison module to keep the dependency graph acyclic. It was integrated with a separate merge commit. Git resolved both features’ additions to the security configuration automatically. A report-only commit follows the tested tip. The original checkout, both feature worktrees and the combined worktree were checked for cleanliness before delivery. The implementation phase ended with local commits. Submission verification is recorded below.

### Feature commits

- 948e7ee test(search): isolate comparison database from catalog fixtures
- 2c75653 refactor(search): keep comparison domain dependencies acyclic
- e04b91f test(search): verify comparison visibility and normalization
- 76144d0 feat(search): implement variant-aware product comparison API

- 8f0a5e9 feat(admin): manage voucher definitions and issue customer entitlements

### Compare Products changed files

- `demo/src/main/java/com/example/demo/catalog/converter/ProductComparisonConverter.java`
- `demo/src/main/java/com/example/demo/catalog/dto/request/ProductComparisonRequest.java`
- `demo/src/main/java/com/example/demo/catalog/dto/response/ProductComparison.java`
- `demo/src/main/java/com/example/demo/catalog/repository/CatalogPricingRepository.java`
- `demo/src/main/java/com/example/demo/catalog/repository/CatalogPricingRepositoryImpl.java`
- `demo/src/main/java/com/example/demo/catalog/repository/ProductRepository.java`
- `demo/src/main/java/com/example/demo/catalog/service/ProductComparisonService.java`
- `demo/src/main/java/com/example/demo/catalog/service/ProductComparisonServiceImpl.java`
- `demo/src/main/java/com/example/demo/common/security/CatalogSecurityConfiguration.java`
- `demo/src/main/java/com/example/demo/comparison/controller/ProductComparisonController.java`
- `demo/src/main/java/com/example/demo/comparison/service/ComparisonService.java`
- `demo/src/main/java/com/example/demo/comparison/service/ComparisonServiceImpl.java`
- `demo/src/main/java/com/example/demo/documentation/OpenApiConfiguration.java`
- `demo/src/main/java/com/example/demo/review/repository/ProductReviewRepository.java`
- `demo/src/main/java/com/example/demo/review/service/ReviewStatisticsService.java`
- `demo/src/main/java/com/example/demo/review/service/impl/ReviewStatisticsServiceImpl.java`
- `demo/src/test/java/com/example/demo/catalog/controller/ProductComparisonIT.java`
- `demo/src/test/java/com/example/demo/catalog/converter/ProductComparisonConverterTest.java`
- `specs/018-compare-products/contracts/api.md`
- `specs/018-compare-products/data-model.md`
- `specs/018-compare-products/plan.md`
- `specs/018-compare-products/quickstart.md`
- `specs/018-compare-products/spec.md`
- `specs/018-compare-products/tasks.md`

### Admin Voucher Management changed files

- `demo/src/main/java/com/example/demo/common/security/CatalogSecurityConfiguration.java`
- `demo/src/main/java/com/example/demo/user/service/AdminCustomerService.java`
- `demo/src/main/java/com/example/demo/voucher/controller/AdminVoucherController.java`
- `demo/src/main/java/com/example/demo/voucher/dto/request/AdminVoucherDefinition.java`
- `demo/src/main/java/com/example/demo/voucher/dto/request/AdminVoucherFields.java`
- `demo/src/main/java/com/example/demo/voucher/dto/response/AdminVoucherResponse.java`
- `demo/src/main/java/com/example/demo/voucher/exception/AdminVoucherException.java`
- `demo/src/main/java/com/example/demo/voucher/repository/AdminVoucherRepository.java`
- `demo/src/main/java/com/example/demo/voucher/service/AdminVoucherService.java`
- `demo/src/main/java/com/example/demo/voucher/service/impl/AdminVoucherServiceImpl.java`
- `demo/src/main/java/com/example/demo/voucher/validator/AdminVoucherValidator.java`
- `demo/src/test/java/com/example/demo/voucher/controller/AdminVoucherIT.java`
- `demo/src/test/java/com/example/demo/voucher/validator/AdminVoucherValidatorTest.java`
- `specs/019-admin-voucher-management/contracts/api.md`
- `specs/019-admin-voucher-management/data-model.md`
- `specs/019-admin-voucher-management/plan.md`
- `specs/019-admin-voucher-management/quickstart.md`
- `specs/019-admin-voucher-management/spec.md`
- `specs/019-admin-voucher-management/tasks.md`

## Decisions and deviations

Exact category matching was chosen over ancestor grouping because the catalog has a single authoritative assigned category per product. Representative selection reuses price-first ordering. Curated fact keys and conservative conversion prevent speculative cross-unit matching. Disabling was selected over adding a deletion or archival model. The issued benefit and quota terms freeze after the first grant, while display metadata uses a separate update path. Direct issuance reuses per-customer usage and entitlement records, with duplicate protection in the same database transaction as the existing definition lock. The original customer APIs remain the public integration point.

## Remaining work

- Frontend owns LocalStorage selection, variant interaction, unavailable-value display and API integration. Backend docs include the contract and examples. Frontend runtime verification remains open.
- Brand counts and filter options live on divergent `origin/main`. Integrating that branch requires separate review of its search behavior and merge conflicts.
- Advanced analytics, automated campaigns, payment and refunds are outside scope.

## Pull request submission verification

The refreshed target `origin/draft/version-1` at `c420c4f6cab6a4b2d827830dfcfeae8428cd78e5` was already an ancestor of the combined branch. Both feature tips were present. Synchronizing was a no-op and produced no conflicts. The combined diff contains no migration changes, deleted files, or build artifacts. Brand counts and filter options remain exclusive to the divergent `origin/main` history.

A fresh `bash ./mvnw clean verify` from `demo/` at `5db4d949f1dae8f5a3949bea2b970f6ec0b9d145` passed on Java 25 with Docker-backed PostgreSQL and the actual sibling AI service. Surefire passed **1,053** tests and Failsafe passed **972** tests for **2,025** total, with zero failures, errors, and skips. Existing migration regressions passed. The submission commit records these results and tracks the frontend guide, with documentation as its only change.
